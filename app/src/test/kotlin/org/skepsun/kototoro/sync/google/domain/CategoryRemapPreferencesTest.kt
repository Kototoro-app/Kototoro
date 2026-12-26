package org.skepsun.kototoro.sync.google.domain

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.remapOnce
import org.skepsun.kototoro.favourites.data.FavouriteCategoryDisplayPreferences
import org.skepsun.kototoro.favourites.domain.library.FavouriteFolderSortPrefs
import org.skepsun.kototoro.list.domain.ListSortOrder
import org.skepsun.kototoro.space.domain.SpaceId

class CategoryRemapPreferencesTest {

    // Category 1 moves away while category 5 takes its number.
    private val mapping = mapOf(1L to 900L, 5L to 1L)

    @Test
    fun `repeating an interrupted run moves nothing twice`() {
        val files = HashMap<String, SharedPreferences>()
        val context = mockk<Context> {
            every { getSharedPreferences(any(), any()) } answers { files.getOrPut(firstArg()) { MemorySyncPreferences() } }
        }
        val display = FavouriteCategoryDisplayPreferences(context)
        val space = SpaceId("manga")
        display.setHiddenCategoryIds(space, setOf(1, 5, 7))

        repeat(2) { display.remapCategories(mapping, "run") }
        assertEquals(setOf(900L, 1L, 7L), display.getHiddenCategoryIds(space))

        display.remapCategories(mapOf(7L to 8L), "another run")
        assertEquals(setOf(900L, 1L, 8L), display.getHiddenCategoryIds(space))
    }

    @Test
    fun `the marker never syncs`() {
        val prefs = MemorySyncPreferences()
        prefs.remapOnce("run") { putString("a", "b") }
        assertEquals(setOf("a"), prefs.all.keys.filter(SettingsSyncMerger::isSyncableKey).toSet())
    }

    @Test
    fun `folder orders follow their category`() {
        val prefs = FavouriteFolderSortPrefs(
            orders = mapOf((1L to "f") to ListSortOrder.NEWEST, (5L to "f") to ListSortOrder.RATING),
            manualOrders = mapOf((5L to "g") to listOf(3L)),
        ).remapCategories(mapping)
        assertEquals(mapOf((900L to "f") to ListSortOrder.NEWEST, (1L to "f") to ListSortOrder.RATING), prefs.orders)
        assertEquals(mapOf((1L to "g") to listOf(3L)), prefs.manualOrders)
    }
}
