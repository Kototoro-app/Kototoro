package org.skepsun.kototoro.search.ui.multi

import androidx.lifecycle.ViewModelStore
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.jsonsource.SourceType
import org.skepsun.kototoro.core.jsonsource.SourceTypeIdentifier
import org.skepsun.kototoro.core.model.LocalMangaSource
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.explore.data.ContentSourcesRepository
import org.skepsun.kototoro.explore.data.SourcePreset
import org.skepsun.kototoro.explore.data.SourcePresetsRepository
import org.skepsun.kototoro.favourites.domain.FavouritesRepository
import org.skepsun.kototoro.favourites.domain.GlobalFavoritesState
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.list.domain.ContentListMapper
import org.skepsun.kototoro.list.ui.model.ContentListModel
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentListFilter
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.parsers.model.SortOrder
import org.skepsun.kototoro.search.domain.ALL_SOURCE_TYPES
import org.skepsun.kototoro.search.domain.AdvancedSearchParams
import org.skepsun.kototoro.search.domain.SearchContentKind
import org.skepsun.kototoro.search.domain.InMemorySharedPreferences
import org.skepsun.kototoro.search.domain.SearchFilters
import org.skepsun.kototoro.search.domain.SearchScopePrefs
import org.skepsun.kototoro.search.domain.SearchKind
import org.skepsun.kototoro.search.domain.SearchResults
import org.skepsun.kototoro.search.domain.SearchV2Helper
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    private val store = ViewModelStore()
    private val settings = mockk<AppSettings>()
    private val sources = mockk<ContentSourcesRepository>()
    private val presets = mockk<SourcePresetsRepository>()
    private val identifier = mockk<SourceTypeIdentifier>()
    private val history = mockk<HistoryRepository>()
    private val favourites = mockk<FavouritesRepository>()
    private val mapper = mockk<ContentListMapper>()
    private val factory = mockk<SearchV2Helper.Factory>()
    private val firstSource = source("first")
    private val secondSource = source("second")
    private val firstHelper = mockk<SearchV2Helper>()
    private val secondHelper = mockk<SearchV2Helper>()
    private val localHelper = mockk<SearchV2Helper>()
    private var presetId = 0L
    private val scopePrefs = SearchScopePrefs(InMemorySharedPreferences())

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        every { settings.activeSourcePresetId } answers { presetId }
        every { settings.activeSourcePresetId = any() } answers { presetId = firstArg() }
        every { settings.searchScopePrefs } returns scopePrefs
        every { settings.globalTagBlacklist } returns emptySet()
        every { settings.observeChanges() } returns emptyFlow()
        every { presets.observeAll() } returns flowOf(emptyList())
        every { identifier.getSourceType(any()) } returns SourceType.NATIVE
        coEvery { sources.getEnabledSources() } returns listOf(firstSource, secondSource)
        coEvery { sources.getPinnedSources() } returns setOf(firstSource, secondSource)
        coEvery { sources.getDisabledSources() } returns emptySet()
        coEvery { history.search(any(), any(), any(), any()) } returns emptyList()
        coEvery { favourites.search(any(), any(), any(), any()) } returns emptyList()
        coEvery { mapper.toListModelList(any<Collection<Content>>(), any(), any()) } returns
            listOf(mockk<ContentListModel>(relaxed = true))
        every { factory.create(firstSource) } returns firstHelper
        every { factory.create(secondSource) } returns secondHelper
        every { factory.create(LocalMangaSource) } returns localHelper
        coEvery { localHelper.invoke(any(), any(), any()) } returns null
        coEvery { firstHelper.invoke(any(), any(), any()) } returns result()
        coEvery { secondHelper.invoke(any(), any(), any()) } returns result()
    }

    @AfterEach
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun `pinned cross repository search keeps only enabled pins and does not offer disabled`() = runBlocking {
        coEvery { sources.getPinnedEnabledSourcesAcrossTvBoxRepositories() } returns listOf(secondSource)
        val model = model(query = "")
        model.submitSearch("NO-CLUE TRIP", filters = SearchFilters(pinnedOnly = true, allTvBoxRepositories = true))
        val results = model.awaitIdle()
        assertFalse(results.canSearchDisabledSources)
        coVerify(exactly = 1) { secondHelper.invoke(any(), any(), any()) }
        coVerify(exactly = 0) { firstHelper.invoke(any(), any(), any()) }
        coVerify(exactly = 0) { sources.getDisabledSources() }
    }

    @Test
    fun `other enabled repositories opt in independently of explicitly disabled sources`() = runBlocking {
        coEvery { sources.getEnabledSources() } returns listOf(firstSource)
        coEvery { sources.getEnabledSourcesAcrossTvBoxRepositories() } returns listOf(firstSource, secondSource)
        val disabled = source("disabled")
        val disabledHelper = mockk<SearchV2Helper>()
        every { factory.create(disabled) } returns disabledHelper
        coEvery { disabledHelper.invoke(any(), any(), any()) } returns result()
        coEvery { sources.getDisabledSources() } returns setOf(disabled)
        val model = model()
        model.awaitIdle()
        coVerify(exactly = 0) { secondHelper.invoke(any(), any(), any()) }
        model.applyFilters(model.filters.value.copy(allTvBoxRepositories = true))
        model.awaitIdle()
        coVerify(exactly = 1) { secondHelper.invoke(any(), any(), any()) }
        coVerify(exactly = 0) { disabledHelper.invoke(any(), any(), any()) }
        model.continueSearch()
        model.awaitIdle()
        coVerify(exactly = 1) { disabledHelper.invoke(any(), any(), any()) }
        coVerify(exactly = 1) { secondHelper.invoke(any(), any(), any()) }
    }

    @Test
    fun `retry searches only the failed source and preserves successful results`() = runBlocking {
        coEvery { firstHelper.invoke(any(), any(), any()) } throws IOException("failed")
        val model = model()
        val initial = model.awaitIdle()
        assertEquals(2, initial.completedSources)
        assertEquals(2, initial.totalSources)
        assertEquals(1, initial.failedSources)
        val successful = initial.sections.first { it.source == secondSource }
        coEvery { firstHelper.invoke(any(), any(), any()) } returns result()

        model.retrySource(initial.sections.first { it.source == firstSource })
        val retried = model.awaitIdle()

        assertEquals(0, retried.failedSources)
        // A retry leaves the totals of the search it belongs to alone.
        assertEquals(2, retried.completedSources)
        assertEquals(2, retried.totalSources)
        assertEquals(0, retried.retryTotal)
        assertEquals(successful, retried.sections.first { it.source == secondSource })
        coVerify(exactly = 2) { firstHelper.invoke(any(), any(), any()) }
        coVerify(exactly = 1) { secondHelper.invoke(any(), any(), any()) }
        coVerify(exactly = 1) { history.search(any(), any(), any(), any()) }
    }

    @Test
    fun `applying several filters starts a single search with the complete scope`() = runBlocking {
        val model = model()
        model.awaitIdle()
        val preset = mockk<SourcePreset>()
        every { preset.sources } returns setOf(firstSource.name)
        coEvery { presets.getById(9L) } returns preset

        model.applyFilters(
            SearchFilters(
                sourceTypes = setOf(SourceType.NATIVE),
                contentKinds = setOf(SearchContentKind.MANGA),
                pinnedOnly = true,
                languagePresetId = 9L,
            ),
        )
        model.awaitIdle()

        // The preset narrows this search only: the global browsing preset is left alone.
        assertEquals(0L, presetId)
        assertEquals(9L, scopePrefs.load().languagePresetId)
        coVerify(exactly = 1) { sources.getEnabledSources() }
        coVerify(exactly = 1) { sources.getPinnedSources() }
        coVerify(exactly = 1) { presets.getById(9L) }
        coVerify(exactly = 2) { firstHelper.invoke(any(), any(), any()) }
        coVerify(exactly = 1) { secondHelper.invoke(any(), any(), any()) }
        assertFalse(model.searchState.value.canSearchDisabledSources)
    }

    @Test
    fun `hiding empty sources does not restart a search even with a zero preset id`() = runBlocking {
        val model = model()
        model.awaitIdle()
        model.applyFilters(model.filters.value.copy(hideEmpty = true))
        assertFalse(model.searchState.value.isSearching)
        assertTrue(model.filters.value.hideEmpty)
        coVerify(exactly = 1) { sources.getEnabledSources() }
    }

    @Test
    fun `the hide empty choice is remembered by the next search`() = runBlocking {
        val model = model()
        model.awaitIdle()
        model.applyFilters(model.filters.value.copy(hideEmpty = true))
        assertTrue(scopePrefs.load().hideEmpty)

        // A search screen opened without any scope picks the stored choice up again.
        val remembered = model()
        remembered.awaitIdle()
        assertTrue(remembered.filters.value.hideEmpty)

        remembered.applyFilters(remembered.filters.value.copy(hideEmpty = false))
        assertFalse(scopePrefs.load().hideEmpty)
        val cleared = model()
        cleared.awaitIdle()
        assertFalse(cleared.filters.value.hideEmpty)
    }

    @Test
    fun `advanced criteria reach favourites and history even when the main query is empty`() = runBlocking {
        val advanced = AdvancedSearchParams(title = "Naruto")
        coEvery { favourites.search("", SearchKind.ADVANCED, any(), advanced) } returns listOf(content())

        val model = model(query = "", kind = SearchKind.ADVANCED, advancedTitle = "Naruto")
        val state = model.awaitIdle()

        assertTrue(state.sections.any { it.titleResId == org.skepsun.kototoro.R.string.favourites })
        coVerify(exactly = 1) { favourites.search("", SearchKind.ADVANCED, Int.MAX_VALUE, advanced) }
        coVerify(exactly = 1) { history.search("", SearchKind.ADVANCED, Int.MAX_VALUE, advanced) }
    }

    @Test
    fun `a changed scope cancels the previous search without leaking its progress or results`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        coEvery { firstHelper.invoke(any(), any(), any()) } coAnswers {
            started.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
        }
        val model = model()
        withTimeout(10_000) { started.await() }

        model.applyFilters(model.filters.value.copy(contentKinds = setOf(SearchContentKind.VIDEO)))
        val state = model.awaitIdle()

        assertTrue(cancelled.isCompleted)
        assertEquals(0, state.totalSources)
        assertEquals(0, state.completedSources)
        assertTrue(state.sections.isEmpty())
    }

    @Test
    fun `a scope that follows the global preset resolves it without writing it back`() = runBlocking {
        presetId = 4L
        val preset = mockk<SourcePreset>()
        every { preset.sources } returns setOf(firstSource.name)
        coEvery { presets.getById(4L) } returns preset
        val model = model()
        model.awaitIdle()

        assertEquals(SearchFilters.PRESET_FOLLOW_GLOBAL, model.filters.value.languagePresetId)
        coVerify(exactly = 1) { presets.getById(4L) }
        assertEquals(4L, presetId)
    }

    @Test
    fun `a pinned search preset survives a change of the global browsing preset`() = runBlocking {
        presetId = 4L
        val model = model()
        model.awaitIdle()
        model.applyFilters(model.filters.value.copy(languagePresetId = SearchFilters.PRESET_ALL))
        model.awaitIdle()

        presetId = 6L
        model.retry()
        model.awaitIdle()

        assertEquals(SearchFilters.PRESET_ALL, model.filters.value.languagePresetId)
        coVerify(exactly = 0) { presets.getById(6L) }
        assertEquals(6L, presetId)
    }

    @Test
    fun `blank initial query stays idle until submitSearch and cancelAndReset clears state`() = runBlocking {
        val model = model(query = "")
        assertFalse(model.searchState.value.isSearching)
        assertFalse(model.searchState.value.hasSearched)
        assertTrue(model.list.value.isEmpty())
        coVerify(exactly = 0) { sources.getEnabledSources() }

        model.submitSearch(query = "Naruto")
        model.awaitIdle()
        assertEquals("Naruto", model.query)
        assertTrue(model.searchState.value.hasSearched)
        assertTrue(model.searchState.value.sections.isNotEmpty())

        model.cancelAndReset()
        assertEquals("", model.query)
        assertFalse(model.searchState.value.hasSearched)
        assertTrue(model.searchState.value.sections.isEmpty())
    }

    @Test
    fun `applyFiltersAndAdvanced preserves AUTHOR kind when no advanced criteria are active`() = runBlocking {
        val model = model(query = "")
        model.submitSearch(query = "Oda", kind = SearchKind.AUTHOR)
        model.awaitIdle()
        assertEquals(SearchKind.AUTHOR, model.kind)

        model.applyFiltersAndAdvanced(
            filters = SearchFilters(hideEmpty = true),
            query = "Oda",
            advancedQuery = null,
        )
        model.awaitIdle()
        assertEquals(SearchKind.AUTHOR, model.kind)
    }

    private fun model(
        query: String = "query",
        kind: SearchKind = SearchKind.SIMPLE,
        advancedTitle: String = "",
    ) = SearchViewModel(
        query = query,
        kind = kind,
        advancedTitle = advancedTitle,
        advancedTags = "",
        advancedAuthor = "",
        initialPinnedOnly = false,
        initialHideEmpty = false,
        sourceTypeNames = ALL_SOURCE_TYPES.map { it.name },
        contentKindNames = null,
        mangaListMapper = mapper,
        searchHelperFactory = factory,
        sourcesRepository = sources,
        sourceTypeIdentifier = identifier,
        appSettings = settings,
        sourcePresetsRepository = presets,
        globalFavoritesState = mockk<GlobalFavoritesState>(),
        historyRepository = history,
        favouritesRepository = favourites,
    ).also { store.put("search", it) }

    private suspend fun SearchViewModel.awaitIdle() = withTimeout(10_000) {
        searchState.first { !it.isSearching }
    }

    private fun result() = SearchResults(
        listFilter = ContentListFilter(query = "query"),
        sortOrder = SortOrder.RELEVANCE,
        manga = listOf(content()),
    )

    private fun content() = Content(
        id = 1L,
        title = "Naruto",
        altTitles = emptySet(),
        url = "/work/1",
        publicUrl = "https://example.test/work/1",
        rating = 0f,
        contentRating = null,
        coverUrl = null,
        tags = emptySet(),
        state = null,
        authors = emptySet(),
        source = firstSource,
    )

    private fun source(name: String) = object : ContentSource {
        override val name = name
        override val locale = ""
        override val contentType = ContentType.MANGA
    }
}
