package org.skepsun.kototoro.search.ui.multi

import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome
import org.skepsun.kototoro.sourcescore.domain.SourceOp
import org.skepsun.kototoro.sourcescore.SourceProbeSubject
import org.skepsun.kototoro.parsers.model.ContentListFilterCapabilities
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.edition.EditionProfile
import androidx.lifecycle.ViewModelStore
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.util.concurrent.CopyOnWriteArrayList
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreService
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreStateStore
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreSwitches
import org.skepsun.kototoro.search.domain.searchSourcesInParallel
import org.skepsun.kototoro.sourcescore.MemoryProbeDao
import org.skepsun.kototoro.sourcescore.SourceScoreRanker
import org.skepsun.kototoro.sourcescore.data.SourceProbeEntity
import org.skepsun.kototoro.sourcescore.domain.SourceScoring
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
import org.skepsun.kototoro.core.prefs.TriStateOption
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
import org.skepsun.kototoro.sourcescore.SourceProbeTracker
import org.skepsun.kototoro.sourcescore.domain.SourceProbeEvent
import org.skepsun.kototoro.sourcescore.domain.SourceProbeSink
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
    private val probeEvents = java.util.concurrent.CopyOnWriteArrayList<SourceProbeEvent>()
    private val probeTracker = SourceProbeTracker(
        sink = object : SourceProbeSink {
            override fun record(event: SourceProbeEvent) {
                probeEvents += event
            }
        },
        isNetworkVerified = { true },
    )

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        every { settings.activeSourcePresetId } answers { presetId }
        every { settings.activeSourcePresetId = any() } answers { presetId = firstArg() }
        every { settings.searchScopePrefs } returns scopePrefs
        every { settings.globalTagBlacklist } returns emptySet()
        every { settings.observeChanges() } returns emptyFlow()
        every { settings.isIncognitoModeEnabled(any()) } returns false
        every { settings.incognitoModeForNsfw } returns TriStateOption.ASK
        every { sources.onPageOpened() } just io.mockk.Runs
        every { presets.observeAll() } returns flowOf(emptyList())
        every { identifier.getSourceType(any()) } returns SourceType.NATIVE
        coEvery { sources.getEnabledSources() } returns listOf(firstSource, secondSource)
        coEvery { sources.getPinnedSources() } returns setOf(firstSource, secondSource)
        coEvery { sources.getDisabledSources() } returns emptySet()
        coEvery { sources.sortSearchSources(any()) } answers { firstArg() }
        coEvery { history.search(any(), any(), any(), any()) } returns emptyList()
        coEvery { favourites.search(any(), any(), any(), any()) } returns emptyList()
        coEvery { mapper.toListModelList(any<Collection<Content>>(), any(), any()) } returns
            listOf(mockk<ContentListModel>(relaxed = true))
        every { factory.create(firstSource) } returns firstHelper
        every { factory.create(secondSource) } returns secondHelper
        every { factory.create(LocalMangaSource) } returns localHelper
        coEvery { localHelper.invoke(any(), any(), any(), any()) } returns null
        coEvery { firstHelper.invoke(any(), any(), any(), any()) } returns result()
        coEvery { secondHelper.invoke(any(), any(), any(), any()) } returns result()
    }

    @AfterEach
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun `edition filters reach the actual query and local manga search`() = runBlocking {
        val model = model(query = "")
        val stale = SearchFilters(
            sourceTypes = setOf(SourceType.JSON_TVBOX),
            contentKinds = setOf(SearchContentKind.VIDEO),
            allTvBoxRepositories = true,
        )
        coEvery { sources.getEnabledSourcesAcrossTvBoxRepositories() } returns emptyList()
        model.submitSearch("  manga  ", filters = stale)
        model.awaitIdle()
        assertEquals(if (EditionProfile.isPure) SearchFilters() else stale, model.filters.value)
        coVerify(exactly = if (EditionProfile.isPure) 0 else 1) {
            sources.getEnabledSourcesAcrossTvBoxRepositories()
        }
        coVerify(exactly = if (EditionProfile.isPure) 1 else 0) {
            localHelper.invoke("manga", SearchKind.SIMPLE, null, any())
        }
        coVerify(exactly = if (EditionProfile.isPure) 1 else 0) {
            firstHelper.invoke("manga", SearchKind.SIMPLE, null, any())
        }
    }

    @Test
    fun `pinned cross repository search keeps only enabled pins and does not offer disabled`() = runBlocking {
        coEvery { sources.getPinnedEnabledSourcesAcrossTvBoxRepositories() } returns listOf(secondSource)
        val model = model(query = "")
        model.submitSearch("NO-CLUE TRIP", filters = SearchFilters(pinnedOnly = true, allTvBoxRepositories = true))
        val results = model.awaitIdle()
        assertFalse(results.canSearchDisabledSources)
        coVerify(exactly = if (EditionProfile.isPure) 0 else 1) {
            sources.getPinnedEnabledSourcesAcrossTvBoxRepositories()
        }
        coVerify(exactly = 1) { secondHelper.invoke(any(), any(), any(), any()) }
        coVerify(exactly = if (EditionProfile.isPure) 1 else 0) { firstHelper.invoke(any(), any(), any(), any()) }
        coVerify(exactly = 0) { sources.getDisabledSources() }
    }

    @Test
    fun `other enabled repositories opt in independently of explicitly disabled sources`() = runBlocking {
        val expectedSecondCalls = if (EditionProfile.isPure) 0 else 1
        coEvery { sources.getEnabledSources() } returns listOf(firstSource)
        coEvery { sources.getEnabledSourcesAcrossTvBoxRepositories() } returns listOf(firstSource, secondSource)
        val disabled = source("disabled")
        val disabledHelper = mockk<SearchV2Helper>()
        every { factory.create(disabled) } returns disabledHelper
        coEvery { disabledHelper.invoke(any(), any(), any(), any()) } returns result()
        coEvery { sources.getDisabledSources() } returns setOf(disabled)
        val model = model()
        model.awaitIdle()
        coVerify(exactly = 0) { secondHelper.invoke(any(), any(), any(), any()) }
        model.applyFilters(model.filters.value.copy(allTvBoxRepositories = true))
        model.awaitIdle()
        coVerify(exactly = expectedSecondCalls) { secondHelper.invoke(any(), any(), any(), any()) }
        coVerify(exactly = 0) { disabledHelper.invoke(any(), any(), any(), any()) }
        model.continueSearch()
        model.awaitIdle()
        coVerify(exactly = 1) { disabledHelper.invoke(any(), any(), any(), any()) }
        coVerify(exactly = expectedSecondCalls) { secondHelper.invoke(any(), any(), any(), any()) }
    }

    @Test
    fun `retry searches only the failed source and preserves successful results`() = runBlocking {
        coEvery { firstHelper.invoke(any(), any(), any(), any()) } throws IOException("failed")
        val model = model()
        val initial = model.awaitIdle()
        assertEquals(2, initial.completedSources)
        assertEquals(2, initial.totalSources)
        assertEquals(1, initial.failedSources)
        val successful = initial.sections.first { it.source == secondSource }
        coEvery { firstHelper.invoke(any(), any(), any(), any()) } returns result()

        model.retrySource(initial.sections.first { it.source == firstSource })
        val retried = model.awaitIdle()

        assertEquals(0, retried.failedSources)
        // A retry leaves the totals of the search it belongs to alone.
        assertEquals(2, retried.completedSources)
        assertEquals(2, retried.totalSources)
        assertEquals(0, retried.retryTotal)
        assertEquals(successful, retried.sections.first { it.source == secondSource })
        coVerify(exactly = 2) { firstHelper.invoke(any(), any(), any(), any()) }
        coVerify(exactly = 1) { secondHelper.invoke(any(), any(), any(), any()) }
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
        coVerify(exactly = 2) { firstHelper.invoke(any(), any(), any(), any()) }
        coVerify(exactly = 1) { secondHelper.invoke(any(), any(), any(), any()) }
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
        coEvery { firstHelper.invoke(any(), any(), any(), any()) } coAnswers {
            started.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
        }
        val model = model()
        withTimeout(10_000) { started.await() }

        model.applyFilters(model.filters.value.copy(sourceTypes = setOf(SourceType.MIHON)))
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

    /** Runs the search through the real helper, so what counts is the request and not the helper's answer. */
    private fun probeSearch(
        isEligible: () -> Boolean = { true },
        canSearch: Boolean = true,
        load: suspend () -> List<Content>,
    ): List<SourceProbeOutcome> {
        val repository = mockk<ContentRepository>(moreInterfaces = arrayOf(SourceProbeSubject::class)) {
            every { source } returns firstSource
            every { sortOrders } returns setOf(SortOrder.RELEVANCE)
            every { defaultSortOrder } returns SortOrder.RELEVANCE
            every { filterCapabilities } returns ContentListFilterCapabilities(isSearchSupported = canSearch)
            coEvery { getList(any(), any(), any()) } coAnswers { load() }
            every { (this@mockk as SourceProbeSubject).isProbeEligible() } answers { isEligible() }
            every { (this@mockk as SourceProbeSubject).mayRequireLogin() } returns false
            every { (this@mockk as SourceProbeSubject).addressMoves } returns 0
        }
        every { settings.isNsfwContentDisabled } returns false
        coEvery { sources.getEnabledSources() } returns listOf(firstSource)
        every { factory.create(firstSource) } returns SearchV2Helper(
            source = firstSource,
            mangaRepositoryFactory = mockk { every { create(firstSource) } returns repository },
            dataRepository = mockk(relaxed = true),
            settings = settings,
        )
        runBlocking { model().awaitIdle() }
        return probeEvents.map { it.outcome }
    }

    @Test
    fun `an answered search counts, with matches or without`() {
        org.junit.jupiter.api.Assumptions.assumeFalse(EditionProfile.isPure)
        assertEquals(listOf(SourceProbeOutcome.OK), probeSearch { listOf(content()) })
        assertEquals(SourceOp.SEARCH, probeEvents.single().op)
        probeEvents.clear()
        assertEquals(listOf(SourceProbeOutcome.OK), probeSearch { emptyList() })
    }

    @Test
    fun `a search that was never sent counts nothing`() {
        assertEquals(emptyList<SourceProbeOutcome>(), probeSearch(canSearch = false) { error("not asked") })
    }

    @Test
    fun `a failed search counts as a failure`() {
        org.junit.jupiter.api.Assumptions.assumeFalse(EditionProfile.isPure)
        assertEquals(listOf(SourceProbeOutcome.FAIL), probeSearch { error("broken page") })
    }

    @Test
    fun `a source away from its public address counts nothing, also when it moves during the search`() {
        assertEquals(emptyList<SourceProbeOutcome>(), probeSearch(isEligible = { false }) { listOf(content()) })
        var isAtHome = true
        val moved = probeSearch(isEligible = { isAtHome }) {
            isAtHome = false
            listOf(content())
        }
        assertEquals(emptyList<SourceProbeOutcome>(), moved)
    }

    @Test
    fun `an incognito search counts nothing`() {
        every { settings.isIncognitoModeEnabled(any()) } returns true
        assertEquals(emptyList<SourceProbeOutcome>(), probeSearch { listOf(content()) })
    }

    // ---- The order in which sources are asked

    private val probeDao = MemoryProbeDao()

    /** The real ranker over what this device has measured; public scores are off. */
    private val ranker = SourceScoreRanker(
        SourceScoreService(
            probes = probeDao,
            scores = mockk(),
            api = mockk(),
            stateStore = object : SourceScoreStateStore {
                override fun read(): String? = null
                override fun write(value: String?): Boolean = true
            },
            switches = { SourceScoreSwitches() },
        ),
    )

    private fun measured(name: String, ok: Int, fail: Int) = runBlocking {
        val today = SourceScoring.dayOf(System.currentTimeMillis())
        probeDao.upsert(SourceProbeEntity(today, name, "manga", "details", false, ok, fail, 0, 0, ""))
    }

    /** The names of [enabled] in the order they are asked, with a request pool that takes one after the other. */
    private fun askedOrder(enabled: List<ContentSource>, pinned: Set<String> = emptySet()): List<String> {
        coEvery { sources.getEnabledSources() } returns enabled
        // As ContentSourcesRepository does it, with the reader's own order already applied to the list.
        coEvery { sources.sortSearchSources(any()) } coAnswers { ranker.searchOrder(firstArg(), pinned, ranker.refresh()) }
        val helper = mockk<SearchV2Helper> { coEvery { this@mockk.invoke(any(), any(), any(), any()) } returns result() }
        val asked = CopyOnWriteArrayList<String>()
        for (source in enabled) {
            every { factory.create(source) } answers {
                asked += source.name
                helper
            }
        }
        mockkStatic("org.skepsun.kototoro.search.domain.SearchRulesKt")
        try {
            coEvery { searchSourcesInParallel<ContentSource, Any?>(any(), any(), any(), any()) } coAnswers {
                val search = arg<suspend (ContentSource) -> Any?>(2)
                val onResult = arg<suspend (ContentSource, Any?) -> Unit>(3)
                for (source in firstArg<List<ContentSource>>()) onResult(source, search(source))
            }
            val state = runBlocking { model().awaitIdle() }
            assertEquals(enabled.size, state.completedSources)
        } finally {
            unmockkStatic("org.skepsun.kototoro.search.domain.SearchRulesKt")
        }
        return asked
    }

    @Test
    fun `while nothing is measured a search asks in the reader's own order`() {
        val names = listOf("M", "C", "X", "A", "T", "B", "Z", "D", "K", "E")
        assertEquals(names, askedOrder(names.map(::source)))
    }

    @Test
    fun `a search asks pinned sources first and then the better ones`() {
        measured("PIN_BAD", ok = 0, fail = 30)
        measured("BAD", ok = 0, fail = 30)
        measured("GOOD", ok = 30, fail = 0)
        val enabled = listOf("BAD", "PIN_NEW", "UNKNOWN", "GOOD", "PIN_BAD").map(::source)
        assertEquals(
            listOf("PIN_NEW", "PIN_BAD", "GOOD", "UNKNOWN", "BAD"),
            askedOrder(enabled, pinned = setOf("PIN_BAD", "PIN_NEW")),
        )
    }

    @Test
    fun `a search leaves sources of the same score as the reader arranged them`() {
        val same = listOf("S3", "S1", "S4", "S2")
        same.forEach { measured(it, ok = 20, fail = 5) }
        measured("BEST", ok = 60, fail = 0)
        assertEquals(listOf("BEST") + same, askedOrder((same + "BEST").map(::source)))
    }

    @Test
    fun `a search gives no place to a source for being untried`() {
        val tried = List(20) { "T%02d".format(it) }
        tried.forEachIndexed { index, name -> measured(name, ok = 100 - index, fail = index) }
        // The 8th place would be its on the Explore page.
        assertEquals(tried + "NEW", askedOrder((listOf("NEW") + tried.reversed()).map(::source)))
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
        probeTracker = probeTracker,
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
