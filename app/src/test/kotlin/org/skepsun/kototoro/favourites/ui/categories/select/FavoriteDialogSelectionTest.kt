package org.skepsun.kototoro.favourites.ui.categories.select

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.google.android.material.checkbox.MaterialCheckBox
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.FavouriteCategory
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.favourites.domain.FavouritesRepository
import org.skepsun.kototoro.favourites.ui.categories.select.compose.setCategoryChoice
import org.skepsun.kototoro.favourites.ui.categories.select.model.ContentCategoryItem
import org.skepsun.kototoro.list.domain.ListSortOrder
import org.skepsun.kototoro.list.ui.model.LoadingState
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class FavoriteDialogSelectionTest {
    @Test
    fun undoAndRemovalRefreshTheSameSelectionWithoutChangingCategories() = runBlocking {
        val category = FavouriteCategory(10, "Later", 0, ListSortOrder.NEWEST, Instant.EPOCH, false, true)
        val source = object : ContentSource {
            override val name = "test"
            override val locale = "en"
            override val contentType = ContentType.MANGA
        }
        val books = listOf(1L, 2L).map { key ->
            Content(key, "Book $key", emptySet(), "", "", 0f, null, null, emptySet(), null,
                emptySet(), source = source)
        }
        val members = MutableStateFlow(emptySet<Long>())
        val repository = mockk<FavouritesRepository> {
            every { observeCategories() } returns flowOf(listOf(category))
            coEvery { getCategoriesIds(any<Collection<Long>>()) } coAnswers {
                firstArg<Collection<Long>>().associateWith { if (it in members.value) setOf(10L) else emptySet() }
            }
        }
        val data = mockk<ContentDataRepository> {
            every { observeFavoritesTrigger(true) } returns members.map { setOf("favourites") }
        }
        val settings = mockk<AppSettings>(relaxed = true) { every { observeChanges() } returns flowOf(null) }
        Dispatchers.setMain(UnconfinedTestDispatcher())
        try {
            val model = FavoriteDialogViewModel(
                SavedStateHandle(), repository, data, settings, mockk(),
                mockk { every { currentSpaceId } returns null }, mockk(),
            )
            try {
                withTimeout(10_000) {
                    val rows = model.content.mapNotNull { it.items.singleOrNull() as? ContentCategoryItem }
                    model.initialize(books)
                    val observer = launch { rows.collect() }
                    assertEquals(MaterialCheckBox.STATE_UNCHECKED, rows.first().checkedState)
                    members.value = setOf(1, 2)
                    rows.first { it.checkedState == MaterialCheckBox.STATE_CHECKED }
                    observer.cancelAndJoin()
                    while (model.content.value.items.first() !is LoadingState) delay(10)
                    // Undo while closed, then reopen with the same Activity-scoped model and keys.
                    members.value = emptySet()
                    model.initialize(books)
                    val reopened = launch { rows.collect() }
                    val state = rows.first().checkedState
                    assertEquals(MaterialCheckBox.STATE_UNCHECKED, state)
                    val pending = mutableMapOf<Long, Boolean>()
                    pending.setCategoryChoice(10, state, true)
                    assertEquals(mapOf(10L to true), pending)
                    members.value = setOf(1, 2)
                    rows.first { it.checkedState == MaterialCheckBox.STATE_CHECKED }
                    members.value = setOf(1)
                    rows.first { it.checkedState == MaterialCheckBox.STATE_INDETERMINATE }
                    reopened.cancelAndJoin()
                }
            } finally {
                model.viewModelScope.cancel()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }
}
