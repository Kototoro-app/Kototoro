package org.skepsun.kototoro.search.ui.suggestion

import androidx.lifecycle.ViewModelStore
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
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
import org.skepsun.kototoro.core.jsonsource.ContentGroup
import org.skepsun.kototoro.core.jsonsource.OriginGroup
import org.skepsun.kototoro.core.jsonsource.SourceTypeIdentifier
import org.skepsun.kototoro.core.model.ContentSourceInfo
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.SearchSuggestionType
import org.skepsun.kototoro.explore.data.ContentSourcesRepository
import org.skepsun.kototoro.explore.data.SourcePresetsRepository
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.favourites.domain.FavouritesRepository
import org.skepsun.kototoro.favourites.domain.GlobalFavoritesState
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.search.domain.LibrarySearchScope
import org.skepsun.kototoro.search.domain.SearchOverlayScope
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentRating
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentTag
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.search.domain.ContentSearchRepository
import org.skepsun.kototoro.search.ui.suggestion.model.SearchSuggestionItem
import org.skepsun.kototoro.space.ui.SpaceBrowseScope
import org.skepsun.kototoro.suggestions.domain.SuggestionRepository
import org.skepsun.kototoro.tracker.domain.feed.FeedCardRow
import org.skepsun.kototoro.tracker.domain.feed.FeedSnapshot
import org.skepsun.kototoro.tracker.domain.feed.FeedSnapshotStore
import org.skepsun.kototoro.tracking.discovery.domain.PreferredTrackingSiteProvider
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteCapabilities
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteDiscoveryService
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteCatalog
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteItem
import org.skepsun.kototoro.tracking.discovery.domain.TrackingEntitySearchResult
import org.skepsun.kototoro.tracking.discovery.domain.EntityType
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class SearchSuggestionViewModelTest {

    private val store = ViewModelStore()
    private val repository = mockk<ContentSearchRepository>()
    private val settings = mockk<AppSettings>()
    private val sources = mockk<ContentSourcesRepository>()
    private val tracking = mockk<TrackingSiteDiscoveryService>()
    private val preferredSite = object : PreferredTrackingSiteProvider {
        override val preferredSite = flowOf(ScrobblerService.MAL)

        override fun getPreferredSite() = ScrobblerService.MAL

        override fun setPreferredSite(service: ScrobblerService) = Unit
    }
    private val favourites = mockk<GlobalFavoritesState>()
    private val favouritesRepository = mockk<FavouritesRepository>()
    private val history = mockk<HistoryRepository>()
    private val recommendations = mockk<SuggestionRepository>()
    private val feedSnapshotStore = mockk<FeedSnapshotStore>()
    private val spaceBrowseScope = mockk<SpaceBrowseScope>()
    private val spaceGroupTab = MutableStateFlow<BrowseGroupTab?>(null)
    private val selectedGroupTab = MutableStateFlow<BrowseGroupTab>(BrowseGroupTab.All)

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        every { settings.activeSourcePresetId } returns 0L
        every { settings.isIncognitoModeEnabled } returns false
        every { settings.isNsfwContentDisabled } returns false
        every { settings.isFeedExcludeNsfw } returns false
        every { settings.isSuggestionsExcludeNsfw } returns false
        every { settings.isHistoryExcludeNsfw } returns false
        every { settings.isFavouritesExcludeNsfw } returns false
        every { settings.globalTagBlacklist } returns emptySet()
        every { settings.suggestionsExcludedSources } returns emptySet()
        every { settings.dismissedFeedEntries } returns emptySet()
        every { settings.searchSuggestionTypes } returns setOf(SearchSuggestionType.QUERIES_RECENT)
        every { settings.observeChanges() } returns emptyFlow()
        every { sources.observeEnabledSources() } returns MutableStateFlow<List<ContentSourceInfo>>(emptyList())
        every { favourites.selectedSourceTags } returns MutableStateFlow(emptySet())
        every { favourites.selectedGroupTab } returns selectedGroupTab
        every { spaceBrowseScope.groupTab } returns spaceGroupTab
        every { feedSnapshotStore.observe() } returns MutableStateFlow(FeedSnapshot.Empty)
        every { tracking.getCapabilities(any()) } returns TrackingSiteCapabilities(
            supportsDiscovery = true,
            supportsTrending = true,
            supportsSearch = true,
            supportsDetails = true,
            supportsStatusSync = true,
            supportsManualBinding = true,
        )
        coEvery { repository.getQuerySuggestion(any(), any()) } answers { listOf(firstArg()) }
        coEvery { repository.getContentSuggestion(any(), any(), any()) } returns emptyList()
        coEvery { history.getAllForLibrarySearch() } returns emptyList()
        coEvery { history.getList(any(), any()) } returns emptyList()
        coEvery { favouritesRepository.getLastContent(any()) } returns emptyList()
        coEvery { tracking.search(any()) } coAnswers { awaitCancellation() }
        coEvery { tracking.searchEntities(any(), any(), any(), any()) } coAnswers { awaitCancellation() }
    }

    @AfterEach
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun `surrounding input whitespace does not hide local suggestions behind a slow remote search`() = runBlocking {
        val model = model()
        model.onQueryChanged("  Slider571 \t")

        val suggestions = withTimeout(10_000) { model.suggestion.first() }

        assertEquals(listOf(SearchSuggestionItem.RecentQuery("Slider571")), suggestions)
        coVerify(exactly = 1) { repository.getQuerySuggestion("Slider571", any()) }
    }

    @Test
    fun `whitespace only input loads recent suggestions without a remote request`() = runBlocking {
        coEvery { repository.getQuerySuggestion(any(), any()) } returns listOf("recent")
        val model = model()
        model.onQueryChanged(" \t ")

        val suggestions = withTimeout(10_000) { model.suggestion.first() }

        assertEquals(listOf(SearchSuggestionItem.RecentQuery("recent")), suggestions)
        coVerify(exactly = 1) { repository.getQuerySuggestion("", any()) }
        coVerify(exactly = 0) { repository.getContentSuggestion(any(), any(), any()) }
        coVerify(exactly = 0) { tracking.search(any()) }
        coVerify(exactly = 0) { tracking.searchEntities(any(), any(), any(), any()) }
    }

    @Test
    fun `failed online suggestions report an error while keeping local matches`() = runBlocking {
        coEvery { tracking.search(any()) } throws IOException("offline")
        coEvery { tracking.searchEntities(any(), any(), any(), any()) } throws IOException("offline")
        val model = model()
        model.setOverlayScope(SearchOverlayScope.Metadata(ScrobblerService.MAL))
        model.onQueryChanged("query")

        val state = withTimeout(10_000) { model.suggestionState.first { it.remoteError != null } }

        assertEquals(listOf(SearchSuggestionItem.RecentQuery("query")), state.items)
        assertFalse(state.isRemoteLoading)
    }

    @Test
    fun `new input shows a clean loading state before the debounce finishes`() = runBlocking {
        val model = model()
        model.onQueryChanged("new query")

        val state = withTimeout(10_000) { model.suggestionState.first() }

        assertEquals("new query", state.query)
        assertTrue(state.isLoading)
        assertTrue(state.items.isEmpty())
        coVerify(exactly = 0) { repository.getQuerySuggestion(any(), any()) }
        coVerify(exactly = 0) { tracking.search(any()) }
    }

    @Test
    fun `a failed work request does not discard successful person suggestions`() = runBlocking {
        coEvery { tracking.search(any()) } throws IOException("offline")
        coEvery { tracking.searchEntities(any(), any(), any(), any()) } returns emptyList()
        coEvery { tracking.searchEntities(ScrobblerService.MAL, EntityType.PERSON, any(), any()) } returns listOf(
            TrackingEntitySearchResult(ScrobblerService.MAL, EntityType.PERSON, 1L, "person"),
        )
        val model = model()
        model.setOverlayScope(SearchOverlayScope.Metadata(ScrobblerService.MAL))
        model.onQueryChanged("query")

        val state = withTimeout(10_000) {
            model.suggestionState.first { !it.isLoading && !it.isRemoteLoading }
        }

        assertEquals(null, state.remoteError)
        val remote = state.items.filterIsInstance<SearchSuggestionItem.TrackingEntityList>().single()
        assertEquals("person", remote.items.single().name)
        assertEquals(EntityType.PERSON, remote.items.single().entityType)
    }

    @Test
    fun `changing the query cancels old online work before waiting for the new debounce`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        coEvery { tracking.search(any()) } coAnswers {
            val catalog = firstArg<TrackingSiteCatalog>()
            if (catalog.query == "old") {
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            } else {
                awaitCancellation()
            }
        }
        val model = model()
        model.setOverlayScope(SearchOverlayScope.Metadata(ScrobblerService.MAL))
        model.onQueryChanged("old")
        val states = Channel<SearchSuggestionState>(Channel.UNLIMITED)
        val collection = launch { model.suggestionState.collect { states.send(it) } }
        try {
            withTimeout(10_000) { started.await() }
            model.onQueryChanged("new")
            val fresh = withTimeout(10_000) {
                var state = states.receive()
                while (state.query != "new") state = states.receive()
                state
            }
            assertTrue(fresh.isLoading)
            assertTrue(fresh.items.isEmpty())
            withTimeout(10_000) { cancelled.await() }
        } finally {
            collection.cancelAndJoin()
        }
    }

    @Test
    fun `recent sources keep disabled entries so they can be switched back on`() = runBlocking {
        val enabled = TestSource("ENABLED_SOURCE")
        val disabled = TestSource("DISABLED_SOURCE")
        every { settings.searchSuggestionTypes } returns setOf(SearchSuggestionType.RECENT_SOURCES)
        every { sources.observeEnabledSources() } returns MutableStateFlow(
            listOf(ContentSourceInfo(enabled, isEnabled = true, isPinned = false)),
        )
        coEvery { repository.getSourcesSuggestion(any<Int>()) } returns listOf(disabled, enabled)
        val model = model(SourceTypeIdentifier())

        val suggestions = withTimeout(10_000) { model.suggestion.first() }

        assertEquals(
            listOf(
                SearchSuggestionItem.SourceTip(disabled, isEnabled = false),
                SearchSuggestionItem.SourceTip(enabled, isEnabled = true),
            ),
            suggestions,
        )
    }

    @Test
    fun `history tab narrows suggestions to history matches and recent queries`() = runBlocking {
        val match = Content(
            id = 7L,
            title = "Frieren",
            altTitles = emptySet(),
            url = "/frieren",
            publicUrl = "https://example.com/frieren",
            rating = -1f,
            contentRating = null,
            coverUrl = null,
            tags = emptySet(),
            state = null,
            authors = emptySet(),
            source = TestSource("HISTORY_SOURCE"),
        )
        coEvery { history.getAllForLibrarySearch() } returns listOf(match)
        coEvery { repository.getQuerySuggestion(any(), any()) } returns listOf("frieren")
        val model = model()
        model.setLibraryScope(LibrarySearchScope.HISTORY)
        model.onQueryChanged("frie")

        val state = withTimeout(10_000) { model.suggestionState.first { !it.isLoading } }

        assertEquals(LibrarySearchScope.HISTORY, state.libraryScope)
        assertEquals(
            listOf(
                SearchSuggestionItem.LibraryMatch(LibrarySearchScope.HISTORY, match),
                SearchSuggestionItem.RecentQuery("frieren"),
            ),
            state.items,
        )
        coVerify(exactly = 0) { repository.getContentSuggestion(any(), any(), any()) }
        coVerify(exactly = 0) { tracking.search(any()) }
    }

    @Test
    fun `page matches list each work once and read the page a single time while typing`() = runBlocking {
        coEvery { history.getAllForLibrarySearch() } returns listOf(
            libraryContent(1L, "Another Frieren Fan Book"),
            libraryContent(2L, "Frieren", url = ""),
            libraryContent(3L, "Frieren", url = "/frieren"),
            libraryContent(4L, "Unrelated"),
        )
        val model = model()
        model.setLibraryScope(LibrarySearchScope.HISTORY)

        model.onQueryChanged("fri")
        val first = withTimeout(10_000) { model.suggestionState.first { !it.isLoading } }
        model.onQueryChanged("frie")
        val second = withTimeout(10_000) { model.suggestionState.first { !it.isLoading && it.query == "frie" } }

        val expected = listOf(3L, 1L)
        assertEquals(expected, first.items.filterIsInstance<SearchSuggestionItem.LibraryMatch>().map { it.content.id })
        assertEquals(expected, second.items.filterIsInstance<SearchSuggestionItem.LibraryMatch>().map { it.content.id })
        coVerify(exactly = 1) { history.getAllForLibrarySearch() }
    }

    @Test
    fun `recommendation matches update when a stored work becomes hidden`() = runBlocking {
        val content = MutableStateFlow(listOf(libraryContent(1L, "Frieren")))
        every { recommendations.observeAll() } returns content
        val model = model()
        model.setLibraryScope(LibrarySearchScope.SUGGESTIONS)
        model.onQueryChanged("frie")
        val updates = Channel<SearchSuggestionState>(Channel.UNLIMITED)
        val collection = launch { model.suggestionState.collect { if (!it.isLoading) updates.send(it) } }
        try {
            withTimeout(10_000) {
                assertEquals(1L, updates.receive().items.filterIsInstance<SearchSuggestionItem.LibraryMatch>()
                    .single().content.id)
                content.value = emptyList()
                assertEquals(listOf(SearchSuggestionItem.RecentQuery("frie")), updates.receive().items)
            }
        } finally {
            collection.cancelAndJoin()
        }
    }

    @Test
    fun `retrying suggestions reads the page again`() = runBlocking {
        coEvery { history.getAllForLibrarySearch() } returns listOf(libraryContent(1L, "Frieren"))
        val model = model()
        model.setLibraryScope(LibrarySearchScope.HISTORY)
        model.onQueryChanged("frie")

        withTimeout(10_000) { model.suggestionState.first { !it.isLoading } }
        coVerify(exactly = 1) { history.getAllForLibrarySearch() }

        model.retrySuggestions()
        withTimeout(10_000) { model.suggestionState.first { !it.isLoading } }

        coVerify(exactly = 2) { history.getAllForLibrarySearch() }
    }

    @Test
    fun `feed tab previews live matching works respecting overrides and dismissed rows`() = runBlocking {
        val kept = feedRow(
            logId = 10L,
            mangaId = 101L,
            title = "Original Title",
            overrideTitle = "Frieren Custom",
            createdAt = 1000L,
        )
        val dismissed = feedRow(
            logId = 11L,
            mangaId = 102L,
            title = "Frieren Dismissed",
            createdAt = 2000L,
        )
        every { settings.dismissedFeedEntries } returns setOf("11:2000")
        every { feedSnapshotStore.observe() } returns MutableStateFlow(
            FeedSnapshot(rows = listOf(kept, dismissed), updateRowsByOwnerId = emptyMap()),
        )
        coEvery { repository.getQuerySuggestion(any(), any()) } returns listOf("frieren")
        val model = model()
        model.setLibraryScope(LibrarySearchScope.FEED)
        model.onQueryChanged("frie")

        val state = withTimeout(10_000) { model.suggestionState.first { !it.isLoading } }

        assertEquals(LibrarySearchScope.FEED, state.libraryScope)
        val matches = state.items.filterIsInstance<SearchSuggestionItem.LibraryMatch>()
        assertEquals(listOf(101L), matches.map { it.content.id })
        assertEquals("Frieren Custom", matches.single().content.title)
        coVerify(exactly = 0) { tracking.search(any()) }
    }

    @Test
    fun `pages without previews only offer recent queries`() = runBlocking {
        coEvery { repository.getQuerySuggestion(any(), any()) } returns listOf("isekai")
        val model = model()
        model.setLibraryScope(LibrarySearchScope.UPDATES)
        model.onQueryChanged("ise")

        val state = withTimeout(10_000) { model.suggestionState.first { !it.isLoading } }

        assertEquals(LibrarySearchScope.UPDATES, state.libraryScope)
        assertEquals(listOf(SearchSuggestionItem.RecentQuery("isekai")), state.items)
        coVerify(exactly = 0) { repository.getContentSuggestion(any(), any(), any()) }
    }

    @Test
    fun `extensions scope stays local and does not trigger remote tracking lookups`() = runBlocking {
        val model = model()
        model.setOverlayScope(SearchOverlayScope.Extensions)
        model.onQueryChanged("frieren")

        val state = withTimeout(10_000) { model.suggestionState.first { !it.isLoading } }

        assertEquals(SearchOverlayScope.Extensions, state.overlayScope)
        assertEquals(listOf(SearchSuggestionItem.RecentQuery("frieren")), state.items)
        coVerify(exactly = 0) { tracking.search(any()) }
        coVerify(exactly = 0) { tracking.searchEntities(any(), any(), any(), any()) }
    }

    @Test
    fun `metadata scope passes active space content type and skips local source lookups`() = runBlocking {
        val captured = mutableListOf<TrackingSiteCatalog>()
        coEvery { tracking.search(capture(captured)) } returns listOf(
            TrackingSiteItem(
                service = ScrobblerService.ANILIST,
                remoteId = 42L,
                title = "Frieren: Beyond Journey's End",
                subtitle = "MANGA · 2020",
                score = 8.7f,
                scoreMax = 10f,
                coverUrl = "https://example.test/cover.jpg",
                url = "https://anilist.co/manga/42",
            ),
        )
        coEvery { tracking.searchEntities(any(), any(), any(), any()) } returns emptyList()
        spaceGroupTab.value = BrowseGroupTab.Content
        val model = model()
        model.setOverlayScope(SearchOverlayScope.Metadata(ScrobblerService.ANILIST))
        model.onQueryChanged("frieren")

        val state = withTimeout(10_000) {
            model.suggestionState.first { !it.isLoading && !it.isRemoteLoading }
        }

        assertEquals(ContentType.MANGA, captured.single().contentType)
        assertEquals(ScrobblerService.ANILIST, captured.single().service)
        val remote = state.items.filterIsInstance<SearchSuggestionItem.TrackingEntityList>().single()
        assertEquals("MANGA · 2020", remote.items.single().subtitle)
        assertEquals("8.7", remote.items.single().scoreText)
        coVerify(exactly = 0) { repository.getContentSuggestion(any(), any(), any()) }
        coVerify(exactly = 0) { repository.getSourcesSuggestion(any(), any(), any()) }
    }

    @Test
    fun `confirmed queries are recorded outside incognito mode`() {
        every { repository.saveSearchQuery(any()) } returns Unit

        model().saveQuery("query")

        verify(exactly = 1) { repository.saveSearchQuery("query") }
    }

    @Test
    fun `confirmed queries are not recorded in incognito mode`() {
        every { settings.isIncognitoModeEnabled } returns true

        model().saveQuery("private query")

        verify(exactly = 0) { repository.saveSearchQuery(any()) }
    }

    private data class TestSource(override val name: String) : ContentSource {
        override val locale = ""
        override val contentType = ContentType.MANGA
    }

    private fun libraryContent(id: Long, title: String, url: String = "/work/$id") = Content(
        id = id,
        title = title,
        altTitles = emptySet(),
        url = url,
        publicUrl = "https://example.com/work/$id",
        rating = -1f,
        contentRating = null,
        coverUrl = null,
        tags = emptySet(),
        state = null,
        authors = emptySet(),
        source = TestSource("HISTORY_SOURCE"),
    )

    private fun feedRow(
        logId: Long,
        mangaId: Long,
        title: String,
        overrideTitle: String? = null,
        createdAt: Long = 1000L,
        isNsfw: Boolean = false,
        tagTitles: List<String> = emptyList(),
        contentGroup: ContentGroup = ContentGroup.MANGA,
    ) = FeedCardRow(
        logId = logId,
        anchorMangaId = mangaId,
        ownerId = mangaId,
        entityId = null,
        preferredLocalMangaId = null,
        chapters = listOf("Ch. 1"),
        createdAt = createdAt,
        unread = true,
        isPinned = false,
        displayMangaId = mangaId,
        title = title,
        altTitle = null,
        coverUrl = null,
        author = null,
        sourceName = "FEED_SOURCE",
        displayUrl = "/feed/$mangaId",
        contentType = if (contentGroup == ContentGroup.VIDEO) ContentType.VIDEO else ContentType.MANGA,
        publicationState = null,
        isNsfw = isNsfw,
        rating = -1f,
        tagIds = emptySet(),
        tagTitles = tagTitles,
        overrideTitle = overrideTitle,
        overrideCoverUrl = null,
        sourceGroupFlags = 1 shl contentGroup.ordinal,
        sourceOriginFlags = 1 shl OriginGroup.NATIVE.ordinal,
    )

    private fun model(
        sourceTypeIdentifier: SourceTypeIdentifier = mockk<SourceTypeIdentifier>(),
    ) = SearchSuggestionViewModel(
        repository = repository,
        settings = settings,
        sourcesRepository = sources,
        sourcePresetsRepository = mockk<SourcePresetsRepository>(),
        sourceTypeIdentifier = sourceTypeIdentifier,
        globalFavoritesState = favourites,
        trackingSiteDiscoveryService = tracking,
        preferredTrackingSiteProvider = preferredSite,
        historyRepository = history,
        favouritesRepository = favouritesRepository,
        localMangaRepository = mockk(),
        suggestionRepository = recommendations,
        feedSnapshotStore = feedSnapshotStore,
        spaceBrowseScope = spaceBrowseScope,
    ).also { store.put("suggestions", it) }

    @Test
    fun `disabling remote metadata suggestions keeps local recent queries without calling tracking search`() = runBlocking {
        coEvery { repository.getQuerySuggestion("frieren", any()) } returns listOf("frieren")
        val model = model()
        model.setRemoteMetadataSuggestionsEnabled(false)
        model.setOverlayScope(SearchOverlayScope.Metadata(ScrobblerService.MAL))
        model.onQueryChanged("frieren")

        val state = withTimeout(10_000) { model.suggestionState.first { !it.isLoading } }

        assertEquals(listOf(SearchSuggestionItem.RecentQuery("frieren")), state.items)
        assertFalse(state.isRemoteLoading)
        coVerify(exactly = 0) { tracking.search(any()) }
        coVerify(exactly = 0) { tracking.searchEntities(any(), any(), any(), any()) }
    }

    @Test
    fun `blank library scope surfaces visual quick-access preview items from the active page`() = runBlocking {
        val item1 = libraryContent(1L, "Frieren")
        val item2 = libraryContent(2L, "Dungeon Meshi")
        coEvery { history.getAllForLibrarySearch() } returns listOf(item1, item2)
        coEvery { repository.getQuerySuggestion("", any()) } returns emptyList()
        val model = model()
        model.setLibraryScope(LibrarySearchScope.HISTORY)
        model.onQueryChanged("")

        val state = withTimeout(10_000) { model.suggestionState.first { !it.isLoading } }

        val preview = state.items.filterIsInstance<SearchSuggestionItem.LibraryPreview>().single()
        assertEquals(LibrarySearchScope.HISTORY, preview.scope)
        assertEquals(listOf(item1, item2), preview.items)
    }

    @Test
    fun `history preview hides what the history page hides`() = runBlocking {
        val visible = libraryContent(1L, "Frieren")
        val adult = libraryContent(2L, "Adult").copy(contentRating = ContentRating.ADULT)
        val blocked = libraryContent(3L, "Blocked").copy(
            tags = setOf(ContentTag("BlockedTag", "blocked", TestSource("HISTORY_SOURCE"))),
        )
        every { settings.isHistoryExcludeNsfw } returns true
        every { settings.globalTagBlacklist } returns setOf("BlockedTag")
        coEvery { history.getAllForLibrarySearch() } returns listOf(adult, blocked, visible)
        coEvery { repository.getQuerySuggestion("", any()) } returns emptyList()
        val model = model()
        model.setLibraryScope(LibrarySearchScope.HISTORY)
        model.onQueryChanged("")

        val state = withTimeout(10_000) { model.suggestionState.first { !it.isLoading } }

        val preview = state.items.filterIsInstance<SearchSuggestionItem.LibraryPreview>().single()
        assertEquals(listOf(visible), preview.items)
    }

    @Test
    fun `feed preview enforces space tab, adult visibility, tag blacklist, and dismissed entries`() = runBlocking {
        val visibleManga = feedRow(1L, 101L, "Visible Manga", contentGroup = ContentGroup.MANGA)
        val otherSpaceAnime = feedRow(2L, 102L, "Other Space Anime", contentGroup = ContentGroup.VIDEO)
        val hiddenNsfw = feedRow(3L, 103L, "Adult Manga", isNsfw = true, contentGroup = ContentGroup.MANGA)
        val blockedTag = feedRow(4L, 104L, "Blocked Tag Manga", tagTitles = listOf("Gore"), contentGroup = ContentGroup.MANGA)
        val dismissed = feedRow(5L, 105L, "Dismissed Manga", contentGroup = ContentGroup.MANGA)

        every { feedSnapshotStore.observe() } returns MutableStateFlow(
            FeedSnapshot(
                rows = listOf(visibleManga, otherSpaceAnime, hiddenNsfw, blockedTag, dismissed),
                updateRowsByOwnerId = emptyMap(),
            ),
        )
        every { settings.isFeedExcludeNsfw } returns true
        every { settings.globalTagBlacklist } returns setOf("Gore")
        every { settings.dismissedFeedEntries } returns setOf("5:1000")
        coEvery { repository.getQuerySuggestion(any(), any()) } returns emptyList()
        spaceGroupTab.value = BrowseGroupTab.Content

        val model = model()
        model.setLibraryScope(LibrarySearchScope.FEED)
        model.onQueryChanged("")

        val blankState = withTimeout(10_000) { model.suggestionState.first { !it.isLoading } }
        val preview = blankState.items.filterIsInstance<SearchSuggestionItem.LibraryPreview>().single()
        assertEquals(listOf("Visible Manga"), preview.items.map { it.title })

        // Switching Space to Video re-derives Feed preview immediately without stale cache bleed.
        spaceGroupTab.value = BrowseGroupTab.Video
        val videoState = withTimeout(10_000) {
            model.suggestionState.first {
                !it.isLoading &&
                    it.items.filterIsInstance<SearchSuggestionItem.LibraryPreview>()
                        .firstOrNull()?.items?.map { c -> c.title } == listOf("Other Space Anime")
            }
        }
        val videoPreview = videoState.items.filterIsInstance<SearchSuggestionItem.LibraryPreview>().single()
        assertEquals(listOf("Other Space Anime"), videoPreview.items.map { it.title })
    }

    @Test
    fun `extensions blank fallback filters adult and blacklisted items using bounded paged reads`() = runBlocking {
        every { settings.searchSuggestionTypes } returns setOf(SearchSuggestionType.MANGA)
        every { settings.isNsfwContentDisabled } returns true
        every { settings.globalTagBlacklist } returns setOf("BlockedTag")
        coEvery { repository.getContentSuggestion("", any(), null) } returns emptyList()

        val hiddenFirstPage = (1L..24L).map { id ->
            libraryContent(id, "Hidden $id").copy(
                contentRating = if (id % 2L == 0L) ContentRating.ADULT else ContentRating.SAFE,
                tags = if (id % 2L == 1L) {
                    setOf(ContentTag("BlockedTag", "blocked", TestSource("HISTORY_SOURCE")))
                } else {
                    emptySet()
                },
            )
        }
        val visibleOnSecondPage = libraryContent(100L, "Visible Clean Title")
        coEvery { history.getList(0, 24) } returns hiddenFirstPage
        coEvery { history.getList(24, 24) } returns listOf(visibleOnSecondPage)
        coEvery { favouritesRepository.getLastContent(24) } returns emptyList()

        val model = model()
        model.setOverlayScope(SearchOverlayScope.Extensions)
        model.onQueryChanged("")

        val state = withTimeout(10_000) { model.suggestionState.first { !it.isLoading } }
        val localList = state.items.filterIsInstance<SearchSuggestionItem.LocalEntityList>().single()
        assertEquals(listOf("Visible Clean Title"), localList.items.map { it.representative.title })
        coVerify(exactly = 0) { history.getAllForLibrarySearch() }
        coVerify(exactly = 0) { favouritesRepository.getAllContent() }
        coVerify(exactly = 1) { history.getList(0, 24) }
        coVerify(exactly = 1) { history.getList(24, 24) }
    }
}
