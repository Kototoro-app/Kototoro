package org.skepsun.kototoro.sync.google.domain

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.core.content.edit
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.favourites.data.FavouriteCategoriesDao
import org.skepsun.kototoro.favourites.data.FavouriteCategoryCoverStore
import org.skepsun.kototoro.favourites.data.FavouriteCategoryDisplayPreferences
import org.skepsun.kototoro.favourites.data.FavouriteCategoryEntity

/** What the next sync does with a journal left behind by a process that died. */
class PureCategoryReconcilerTest {

    private val journal = MemorySyncPreferences().apply {
        edit { putString("journal", """{"token":"run","moves":[{"from":1,"createdAt":10,"to":900}]}""") }
    }
    private val context = mockk<Context>(relaxed = true) {
        every { getSharedPreferences("pure_category_remap", any()) } returns journal
    }
    private val dao = mockk<FavouriteCategoriesDao>()
    private val database = mockk<MangaDatabase> { every { getFavouriteCategoriesDao() } returns dao }
    private val settings = mockk<AppSettings>(relaxed = true)
    private val display = mockk<FavouriteCategoryDisplayPreferences>(relaxed = true)
    private val covers = mockk<FavouriteCategoryCoverStore>(relaxed = true)
    private val reconciler = PureCategoryReconciler(context, database, settings, display, covers)

    @BeforeEach
    fun setUp() {
        mockkStatic(AppWidgetManager::class)
        every { AppWidgetManager.getInstance(any()) } returns null
    }

    @AfterEach
    fun tearDown() = unmockkStatic(AppWidgetManager::class)

    @Test
    fun `preferences are completed when the transaction went through`() = runTest {
        // Number 1 is gone, or belongs to Drive's category by now.
        for (row in listOf(null, category(createdAt = 20))) {
            journal.edit { putString("journal", """{"token":"run","moves":[{"from":1,"createdAt":10,"to":900}]}""") }
            coEvery { dao.findIncludingDeleted(1) } returns row
            reconciler.reconcile(null)
        }
        verify(exactly = 2) { settings.remapFavouriteCategories(mapOf(1L to 900L), "run") }
        verify(exactly = 2) { display.remapCategories(mapOf(1L to 900L), "run") }
        verify(exactly = 2) { covers.remapCategories(mapOf(1L to 900L), "run") }
        assertTrue(journal.all.isEmpty())
    }

    @Test
    fun `preferences stay when the transaction was rolled back`() = runTest {
        coEvery { dao.findIncludingDeleted(1) } returns category(createdAt = 10)
        reconciler.reconcile(null)
        verify(exactly = 0) { settings.remapFavouriteCategories(any(), any()) }
        verify(exactly = 0) { covers.remapCategories(any(), any()) }
        assertTrue(journal.all.isEmpty())
    }

    private fun category(createdAt: Long) = FavouriteCategoryEntity(
        categoryId = 1, createdAt = createdAt, sortKey = 0, title = "t", order = "NEWEST", track = true,
        isVisibleInLibrary = true, deletedAt = 0,
    )
}
