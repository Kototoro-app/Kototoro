package org.skepsun.kototoro.search.ui.multi

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.ui.edition.UiEditionPolicy
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.tracking.discovery.data.TrackingSiteCacheRepository
import org.skepsun.kototoro.tracking.discovery.domain.EntityType
import org.skepsun.kototoro.tracking.discovery.domain.MetadataAdultVisibility
import org.skepsun.kototoro.tracking.discovery.domain.MetadataFilterCapabilities
import org.skepsun.kototoro.tracking.discovery.domain.MetadataFilterCatalog
import org.skepsun.kototoro.tracking.discovery.domain.MetadataSearchFilter
import org.skepsun.kototoro.tracking.discovery.domain.MetadataSeason
import org.skepsun.kototoro.tracking.discovery.domain.MetadataSortOption
import org.skepsun.kototoro.tracking.discovery.domain.MetadataTagOption
import org.skepsun.kototoro.tracking.discovery.domain.TrackingEntitySearchResult
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteCapabilities
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteCatalog
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteCategory
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteDiscoveryService
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteItem
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteItemDetails

@OptIn(ExperimentalCoroutinesApi::class)
class MetadataSearchViewModelTest {

    private val mainDispatcher = StandardTestDispatcher()
    private lateinit var cacheRepository: TrackingSiteCacheRepository
    private lateinit var appSettings: AppSettings
    private var nsfwDisabled: Boolean = false

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        MetadataSearchViewModel.defaultIoDispatcher = mainDispatcher
        nsfwDisabled = false
        cacheRepository = mockk(relaxed = true)
        appSettings = mockk(relaxed = true)
        every { appSettings.isNsfwContentDisabled } answers { nsfwDisabled }
        every { cacheRepository.readCategoryCacheInMemory(any(), any(), any()) } returns null
        every { cacheRepository.readCategoryCache(any(), any(), any()) } returns null
    }

    @AfterEach
    fun tearDown() {
        MetadataSearchViewModel.defaultIoDispatcher = Dispatchers.IO
        Dispatchers.resetMain()
    }

    private fun createVm(
        initialQuery: String,
        initialService: ScrobblerService,
        initialContentType: ContentType?,
        service: TrackingSiteDiscoveryService,
        cache: TrackingSiteCacheRepository = cacheRepository,
        edition: UiEditionPolicy = UiEditionPolicy.Standard,
    ): MetadataSearchViewModel = MetadataSearchViewModel(
        initialQuery = initialQuery,
        initialService = initialService,
        initialContentType = initialContentType,
        trackingSiteDiscoveryService = service,
        cacheRepository = cache,
        appSettings = appSettings,
        edition = edition,
    ).apply {
        ioDispatcher = mainDispatcher
    }

    @Test
    fun `edition constrains restored tracker and subsequent content changes`() {
        val vm = createVm("", ScrobblerService.TMDB, ContentType.VIDEO, fakeDiscoveryService(), edition = EditionProfile.uiPolicy)
        if (EditionProfile.isPure) {
            assertFalse(ScrobblerService.TMDB in vm.uiState.value.availableServices)
            assertTrue(ScrobblerService.ANILIST in vm.uiState.value.availableServices)
            vm.syncContext(ScrobblerService.ANILIST, ContentType.NOVEL)
            vm.selectService(ScrobblerService.TMDB)
            vm.selectContentType(ContentType.VIDEO)
            assertEquals(ScrobblerService.ANILIST, vm.uiState.value.service)
            assertEquals(listOf(ContentType.MANGA), vm.uiState.value.supportedContentTypes)
            assertEquals(ContentType.MANGA, vm.uiState.value.contentType)
        } else {
            assertEquals(ScrobblerService.TMDB, vm.uiState.value.service)
            assertEquals(ContentType.VIDEO, vm.uiState.value.contentType)
            vm.syncContext(ScrobblerService.ANILIST, ContentType.NOVEL)
            assertEquals(ContentType.NOVEL, vm.uiState.value.contentType)
        }
    }

    private fun fakeDiscoveryService(
        workPages: Map<Triple<ScrobblerService, ContentType?, Int>, List<TrackingSiteItem>> = emptyMap(),
        entityPages: Map<Triple<ScrobblerService, EntityType, Int>, List<TrackingEntitySearchResult>> = emptyMap(),
        trendingByCategory: Map<String?, List<TrackingSiteItem>> = emptyMap(),
        failOn: Set<String> = emptySet(),
        workCallCount: AtomicInteger = AtomicInteger(0),
        entityCallCount: AtomicInteger = AtomicInteger(0),
        trendingCallCount: AtomicInteger = AtomicInteger(0),
    ): TrackingSiteDiscoveryService = object : TrackingSiteDiscoveryService {
        override fun getCapabilities(service: ScrobblerService): TrackingSiteCapabilities {
            val categories = when (service) {
                ScrobblerService.ANILIST -> listOf(
                    TrackingSiteCategory("al_manga_trending", 0),
                    TrackingSiteCategory("al_manga_top", 0),
                    TrackingSiteCategory("al_novel_trending", 0),
                    TrackingSiteCategory("al_anime_trending", 0),
                )
                ScrobblerService.TMDB -> listOf(TrackingSiteCategory("tmdb_trending_movies", 0))
                ScrobblerService.MANGAUPDATES -> listOf(
                    TrackingSiteCategory("mu_manga", 0),
                    TrackingSiteCategory("mu_calendar", 0),
                )
                ScrobblerService.KITSU -> listOf(
                    TrackingSiteCategory("calendar", 0),
                    TrackingSiteCategory("trending_anime", 0),
                    TrackingSiteCategory("trending_manga", 0),
                )
                ScrobblerService.MAL -> listOf(
                    TrackingSiteCategory("anime_all", 0),
                    TrackingSiteCategory("manga_all", 0),
                    TrackingSiteCategory("manga_novels", 0),
                )
                else -> emptyList()
            }
            return TrackingSiteCapabilities(
                supportsDiscovery = true,
                supportsTrending = true,
                supportsSearch = service == ScrobblerService.ANILIST ||
                    service == ScrobblerService.MAL ||
                    service == ScrobblerService.TMDB ||
                    service == ScrobblerService.MANGAUPDATES ||
                    service == ScrobblerService.KITSU,
                supportsDetails = true,
                supportsStatusSync = false,
                supportsManualBinding = false,
                discoveryCategories = categories,
            )
        }

        override fun getFilterCapabilities(
            service: ScrobblerService,
            contentType: ContentType?,
            hasQuery: Boolean,
        ): MetadataFilterCapabilities = when (service) {
            ScrobblerService.ANILIST -> MetadataFilterCapabilities(
                supportedSorts = listOf(MetadataSortOption.DEFAULT, MetadataSortOption.SCORE),
                supportsGenres = true,
                supportsBlankQueryFilter = true,
            )
            ScrobblerService.KITSU -> if (hasQuery) {
                MetadataFilterCapabilities.None
            } else {
                MetadataFilterCapabilities(
                    supportedSorts = listOf(MetadataSortOption.DEFAULT, MetadataSortOption.SCORE),
                    supportsBlankQueryFilter = true,
                )
            }
            else -> MetadataFilterCapabilities.None
        }

        override suspend fun getTrending(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
            trendingCallCount.incrementAndGet()
            if ("trending:${catalog.category}" in failOn) {
                error("Simulated trending failure")
            }
            return trendingByCategory[catalog.category].orEmpty()
        }

        override suspend fun search(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
            workCallCount.incrementAndGet()
            if ("work:${catalog.query}:${catalog.page}" in failOn) {
                error("Simulated work search failure")
            }
            return workPages[Triple(catalog.service, catalog.contentType, catalog.page)].orEmpty()
        }

        override suspend fun searchEntities(
            service: ScrobblerService,
            entityType: EntityType,
            query: String,
            page: Int,
        ): List<TrackingEntitySearchResult> {
            entityCallCount.incrementAndGet()
            if ("entity:$query:$page" in failOn || "entity:${entityType.name}:$query:$page" in failOn) {
                error("Simulated entity search failure")
            }
            return entityPages[Triple(service, entityType, page)].orEmpty()
        }

        override suspend fun getDetails(
            service: ScrobblerService,
            remoteId: Long,
            urlHint: String?,
        ): TrackingSiteItemDetails = error("unused")

        override suspend fun getEntityDetails(
            service: ScrobblerService,
            entityType: EntityType,
            remoteId: Long,
            urlHint: String?,
        ): TrackingSiteItemDetails? = null
    }

    @Test
    fun `initial ALL load fetches works, characters, and people in parallel and paginates on drill-down`() = runTest(mainDispatcher) {
        val item1 = TrackingSiteItem(ScrobblerService.ANILIST, 1L, "Berserk")
        val item2 = TrackingSiteItem(ScrobblerService.ANILIST, 2L, "Vagabond")
        val char1 = TrackingEntitySearchResult(ScrobblerService.ANILIST, EntityType.CHARACTER, 10L, "Guts")
        val char2 = TrackingEntitySearchResult(ScrobblerService.ANILIST, EntityType.CHARACTER, 11L, "Griffith")
        val person1 = TrackingEntitySearchResult(ScrobblerService.ANILIST, EntityType.PERSON, 20L, "Kentaro Miura")
        val workCalls = AtomicInteger(0)
        val service = fakeDiscoveryService(
            workPages = mapOf(
                Triple(ScrobblerService.ANILIST, ContentType.MANGA, 0) to listOf(item1),
                Triple(ScrobblerService.ANILIST, ContentType.MANGA, 1) to listOf(item1, item2),
                Triple(ScrobblerService.ANILIST, ContentType.MANGA, 2) to listOf(item2),
            ),
            entityPages = mapOf(
                Triple(ScrobblerService.ANILIST, EntityType.CHARACTER, 0) to listOf(char1),
                Triple(ScrobblerService.ANILIST, EntityType.CHARACTER, 1) to listOf(char2),
                Triple(ScrobblerService.ANILIST, EntityType.PERSON, 0) to listOf(person1),
            ),
            workCallCount = workCalls,
        )
        val vm = createVm("Berserk", ScrobblerService.ANILIST, ContentType.MANGA, service)
        advanceUntilIdle()

        assertEquals(MetadataEntityFilter.ALL, vm.uiState.value.entityFilter)
        assertEquals(listOf(item1), vm.uiState.value.works)
        assertEquals(listOf(char1), vm.uiState.value.characters)
        assertEquals(listOf(person1), vm.uiState.value.persons)
        assertEquals(1, workCalls.get())

        // Drilling into WORK reuses page 0 without an extra network call and supports pagination.
        vm.selectEntityFilter(MetadataEntityFilter.WORK)
        assertEquals(1, workCalls.get())
        assertTrue(vm.uiState.value.hasMore)

        vm.loadNextPage()
        advanceUntilIdle()
        assertEquals(listOf(item1, item2), vm.uiState.value.works)
        assertTrue(vm.uiState.value.hasMore)

        // Duplicate-only page stops pagination automatically.
        vm.loadNextPage()
        advanceUntilIdle()
        assertEquals(listOf(item1, item2), vm.uiState.value.works)
        assertFalse(vm.uiState.value.hasMore)

        // Drilling into CHARACTER also reuses page 0 and paginates independently.
        vm.selectEntityFilter(MetadataEntityFilter.CHARACTER)
        assertEquals(listOf(char1), vm.uiState.value.activeEntities)
        vm.loadNextPage()
        advanceUntilIdle()
        assertEquals(listOf(char1, char2), vm.uiState.value.characters)
    }

    @Test
    fun `submitQuery deduplicates an already-settled live query without refetching`() = runTest(mainDispatcher) {
        val workCalls = AtomicInteger(0)
        val item = TrackingSiteItem(ScrobblerService.ANILIST, 1L, "Frieren")
        val service = fakeDiscoveryService(
            workPages = mapOf(Triple(ScrobblerService.ANILIST, ContentType.MANGA, 0) to listOf(item)),
            workCallCount = workCalls,
        )
        val vm = createVm("", ScrobblerService.ANILIST, ContentType.MANGA, service)
        assertEquals(0, workCalls.get())

        vm.onLiveQueryChanged("Frieren", debounceMs = 0L)
        advanceUntilIdle()
        assertEquals(1, workCalls.get())
        assertEquals(listOf(item), vm.uiState.value.works)

        // Submitting the same settled query must not trigger a second API call.
        vm.submitQuery("  Frieren  ")
        advanceUntilIdle()
        assertEquals(1, workCalls.get())
        assertEquals(listOf(item), vm.uiState.value.works)
    }

    @Test
    fun `backspacing during debounce cancels pending query so only settled query runs`() = runTest(mainDispatcher) {
        val requests = CopyOnWriteArrayList<String>()
        val service = object : TrackingSiteDiscoveryService by fakeDiscoveryService() {
            override suspend fun search(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
                val q = catalog.query.orEmpty()
                requests.add(q)
                return listOf(TrackingSiteItem(ScrobblerService.ANILIST, q.hashCode().toLong(), q))
            }

            override suspend fun searchEntities(
                service: ScrobblerService,
                entityType: EntityType,
                query: String,
                page: Int,
            ): List<TrackingEntitySearchResult> = emptyList()
        }
        val vm = createVm("", ScrobblerService.ANILIST, ContentType.MANGA, service)

        vm.onLiveQueryChanged("one", debounceMs = 0L)
        advanceUntilIdle()
        assertEquals(listOf("one"), vm.uiState.value.works.map { it.title })

        // Type an extra character and backspace before debounce fires.
        vm.onLiveQueryChanged("oner", debounceMs = 300L)
        advanceTimeBy(100L)
        vm.onLiveQueryChanged("one", debounceMs = 300L)
        advanceUntilIdle()

        assertEquals("one", vm.uiState.value.query)
        assertEquals(listOf("one"), vm.uiState.value.works.map { it.title })
        assertFalse(vm.uiState.value.isLoading)
        assertEquals(listOf("one"), requests)
    }

    @Test
    fun `backspacing while in-flight request is running prevents stale completion from overwriting settled results`() = runTest(mainDispatcher) {
        val startedB = CompletableDeferred<Unit>()
        val releaseB = CompletableDeferred<Unit>()
        val pageRequests = CopyOnWriteArrayList<Pair<String, Int>>()
        val service = object : TrackingSiteDiscoveryService by fakeDiscoveryService() {
            override suspend fun search(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
                val q = catalog.query.orEmpty()
                pageRequests.add(q to catalog.page)
                if (q == "oner") {
                    startedB.complete(Unit)
                    releaseB.await()
                }
                return listOf(
                    TrackingSiteItem(
                        ScrobblerService.ANILIST,
                        (q.hashCode().toLong() * 10L) + catalog.page,
                        "$q:${catalog.page}",
                    ),
                )
            }

            override suspend fun searchEntities(
                service: ScrobblerService,
                entityType: EntityType,
                query: String,
                page: Int,
            ): List<TrackingEntitySearchResult> = emptyList()
        }

        val vm = createVm("", ScrobblerService.ANILIST, ContentType.MANGA, service)
        vm.onLiveQueryChanged("one", debounceMs = 0L)
        advanceUntilIdle()
        assertEquals(listOf("one:0"), vm.uiState.value.works.map { it.title })

        // Start in-flight "oner", wait until provider is executing it, then backspace back to "one".
        vm.onLiveQueryChanged("oner", debounceMs = 0L)
        runCurrent()
        startedB.await()

        vm.onLiveQueryChanged("one", debounceMs = 0L)
        releaseB.complete(Unit)
        advanceUntilIdle()

        assertEquals("one", vm.uiState.value.query)
        assertEquals(listOf("one:0"), vm.uiState.value.works.map { it.title })
        assertFalse(vm.uiState.value.isLoading)

        // Subsequent pagination must still belong to "one" page 1.
        vm.selectEntityFilter(MetadataEntityFilter.WORK)
        vm.loadNextPage()
        advanceUntilIdle()
        assertEquals(listOf("one:0", "one:1"), vm.uiState.value.works.map { it.title })
        assertEquals("one" to 1, pageRequests.last())
    }

    @Test
    fun `submitting settled query while newer request is in-flight keeps settled results`() = runTest(mainDispatcher) {
        val startedB = CompletableDeferred<Unit>()
        val releaseB = CompletableDeferred<Unit>()
        val service = object : TrackingSiteDiscoveryService by fakeDiscoveryService() {
            override suspend fun search(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
                val q = catalog.query.orEmpty()
                if (q == "oner") {
                    startedB.complete(Unit)
                    releaseB.await()
                }
                return listOf(TrackingSiteItem(ScrobblerService.ANILIST, q.hashCode().toLong(), q))
            }

            override suspend fun searchEntities(
                service: ScrobblerService,
                entityType: EntityType,
                query: String,
                page: Int,
            ): List<TrackingEntitySearchResult> = emptyList()
        }

        val vm = createVm("", ScrobblerService.ANILIST, ContentType.MANGA, service)
        vm.onLiveQueryChanged("one", debounceMs = 0L)
        advanceUntilIdle()

        vm.onLiveQueryChanged("oner", debounceMs = 0L)
        runCurrent()
        startedB.await()

        vm.submitQuery("one")
        releaseB.complete(Unit)
        advanceUntilIdle()

        assertEquals("one", vm.uiState.value.query)
        assertEquals(listOf("one"), vm.uiState.value.works.map { it.title })
        assertFalse(vm.uiState.value.isLoading)
    }

    @Test
    fun `failed next page records appendError, blocks automatic retry loops, and recovers on explicit retry`() = runTest(mainDispatcher) {
        val page1Item = TrackingSiteItem(ScrobblerService.ANILIST, 1L, "Page 0")
        val page2Item = TrackingSiteItem(ScrobblerService.ANILIST, 2L, "Page 1")
        var failPage1 = true
        val page1Calls = AtomicInteger(0)
        val service = object : TrackingSiteDiscoveryService by fakeDiscoveryService() {
            override suspend fun search(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
                if (catalog.page == 0) return listOf(page1Item)
                page1Calls.incrementAndGet()
                if (failPage1) error("HTTP 429 rate limited")
                return listOf(page2Item)
            }

            override suspend fun searchEntities(
                service: ScrobblerService,
                entityType: EntityType,
                query: String,
                page: Int,
            ): List<TrackingEntitySearchResult> = emptyList()
        }

        val vm = createVm("Frieren", ScrobblerService.ANILIST, ContentType.MANGA, service)
        advanceUntilIdle()
        vm.selectEntityFilter(MetadataEntityFilter.WORK)

        // First near-end load fails.
        vm.loadNextPage()
        advanceUntilIdle()
        assertEquals(1, page1Calls.get())
        assertEquals(listOf(page1Item), vm.uiState.value.works)
        assertNotNull(vm.uiState.value.appendError)
        assertNull(vm.uiState.value.error)
        assertTrue(vm.uiState.value.hasMore)

        // Repeated automatic near-end triggers must NOT retry while appendError is active.
        vm.loadNextPage()
        vm.loadNextPage()
        advanceUntilIdle()
        assertEquals(1, page1Calls.get())

        // Explicit retry clears appendError and loads page 1 cleanly.
        failPage1 = false
        vm.retryNextPage()
        advanceUntilIdle()
        assertEquals(2, page1Calls.get())
        assertNull(vm.uiState.value.appendError)
        assertEquals(listOf(page1Item, page2Item), vm.uiState.value.works)
    }

    @Test
    fun `partial entity failure keeps successful works visible and lets failed characters retry independently`() = runTest(mainDispatcher) {
        val work1 = TrackingSiteItem(ScrobblerService.ANILIST, 1L, "Frieren")
        val char1 = TrackingEntitySearchResult(ScrobblerService.ANILIST, EntityType.CHARACTER, 10L, "Frieren")
        var failCharacters = true
        val workCalls = AtomicInteger(0)
        val service = object : TrackingSiteDiscoveryService by fakeDiscoveryService() {
            override suspend fun search(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
                workCalls.incrementAndGet()
                return listOf(work1)
            }

            override suspend fun searchEntities(
                service: ScrobblerService,
                entityType: EntityType,
                query: String,
                page: Int,
            ): List<TrackingEntitySearchResult> {
                if (entityType == EntityType.CHARACTER) {
                    if (failCharacters) error("Characters timeout")
                    return listOf(char1)
                }
                return emptyList()
            }
        }

        val vm = createVm("Frieren", ScrobblerService.ANILIST, ContentType.MANGA, service)
        advanceUntilIdle()

        assertEquals(listOf(work1), vm.uiState.value.works)
        assertNull(vm.uiState.value.error)
        assertNotNull(vm.uiState.value.charactersError)
        assertEquals(1, workCalls.get())

        // Retrying CHARACTER recovers Characters while preserving Works without re-fetching Works.
        failCharacters = false
        vm.retryEntity(MetadataEntityFilter.CHARACTER)
        advanceUntilIdle()
        assertNull(vm.uiState.value.charactersError)
        assertEquals(listOf(char1), vm.uiState.value.characters)
        assertEquals(listOf(work1), vm.uiState.value.works)
        assertEquals(1, workCalls.get())
    }

    @Test
    fun `switching to uncached failing browse category clears previous posters and deduplicates in-flight fetches`() = runTest(mainDispatcher) {
        val catAItem = TrackingSiteItem(ScrobblerService.ANILIST, 100L, "Trending Hit")
        val startedB = CompletableDeferred<Unit>()
        val releaseB = CompletableDeferred<Unit>()
        val trendingCalls = AtomicInteger(0)
        every { cacheRepository.readCategoryCacheInMemory(ScrobblerService.ANILIST, "al_manga_trending") } returns listOf(catAItem)

        val service = object : TrackingSiteDiscoveryService by fakeDiscoveryService() {
            override suspend fun getTrending(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
                trendingCalls.incrementAndGet()
                if (catalog.category == "al_manga_top") {
                    startedB.complete(Unit)
                    releaseB.await()
                    error("Offline")
                }
                return listOf(catAItem)
            }
        }

        val vm = createVm("", ScrobblerService.ANILIST, ContentType.MANGA, service)
        vm.loadBrowseIfNeeded()
        assertEquals(listOf(catAItem), vm.uiState.value.browseItems)
        assertEquals(0, trendingCalls.get())

        // Select uncached category B: stale category A items must clear immediately.
        vm.selectBrowseCategory("al_manga_top")
        assertTrue(vm.uiState.value.browseItems.isEmpty())
        assertTrue(vm.uiState.value.isBrowseLoading)

        // Calling loadBrowseIfNeeded again while B is in-flight must deduplicate to 1 fetch.
        runCurrent()
        startedB.await()
        vm.loadBrowseIfNeeded()
        releaseB.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, trendingCalls.get())
        assertTrue(vm.uiState.value.browseItems.isEmpty())
        assertNotNull(vm.uiState.value.browseError)
        verify(exactly = 1) { cacheRepository.readCategoryCacheInMemory(ScrobblerService.ANILIST, "al_manga_top") }
    }

    @Test
    fun `explicit media capabilities keep Video off MangaUpdates and expose Novel on Kitsu`() = runTest(mainDispatcher) {
        val service = fakeDiscoveryService()
        val muVm = createVm("", ScrobblerService.MANGAUPDATES, ContentType.MANGA, service)
        assertFalse(ContentType.VIDEO in muVm.uiState.value.supportedContentTypes)
        assertTrue(ContentType.MANGA in muVm.uiState.value.supportedContentTypes)
        assertTrue(ContentType.NOVEL in muVm.uiState.value.supportedContentTypes)

        val kitsuVm = createVm("", ScrobblerService.KITSU, ContentType.NOVEL, service)
        assertTrue(ContentType.NOVEL in kitsuVm.uiState.value.supportedContentTypes)
        assertEquals(ContentType.NOVEL, kitsuVm.uiState.value.contentType)
    }

    @Test
    fun `switching site coerces unsupported entity filters and content types`() = runTest(mainDispatcher) {
        val char1 = TrackingEntitySearchResult(ScrobblerService.ANILIST, EntityType.CHARACTER, 10L, "Guts")
        val tmdbWork = TrackingSiteItem(ScrobblerService.TMDB, 99L, "Frieren")
        val service = fakeDiscoveryService(
            workPages = mapOf(
                Triple(ScrobblerService.TMDB, ContentType.VIDEO, 0) to listOf(tmdbWork),
            ),
            entityPages = mapOf(
                Triple(ScrobblerService.ANILIST, EntityType.CHARACTER, 0) to listOf(char1),
            ),
        )
        val vm = createVm("Frieren", ScrobblerService.ANILIST, ContentType.MANGA, service)
        advanceUntilIdle()

        vm.selectEntityFilter(MetadataEntityFilter.CHARACTER)
        assertEquals(MetadataEntityFilter.CHARACTER, vm.uiState.value.entityFilter)
        assertEquals(listOf(char1), vm.uiState.value.activeEntities)

        // Switching to TMDB coerces CHARACTER -> WORK and MANGA -> VIDEO.
        vm.selectService(ScrobblerService.TMDB)
        advanceUntilIdle()
        assertEquals(ScrobblerService.TMDB, vm.uiState.value.service)
        assertEquals(MetadataEntityFilter.WORK, vm.uiState.value.entityFilter)
        assertEquals(ContentType.VIDEO, vm.uiState.value.contentType)
        assertEquals(listOf(MetadataEntityFilter.WORK), vm.uiState.value.supportedEntityFilters)
        assertEquals(listOf(tmdbWork), vm.uiState.value.works)
    }

    @Test
    fun `error state surfaces cleanly when all buckets fail and retry recovers`() = runTest(mainDispatcher) {
        var shouldFail = true
        val recovered = TrackingSiteItem(ScrobblerService.ANILIST, 7L, "Dune")
        val service = object : TrackingSiteDiscoveryService by fakeDiscoveryService() {
            override suspend fun search(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
                if (shouldFail) error("network down")
                return listOf(recovered)
            }

            override suspend fun searchEntities(
                service: ScrobblerService,
                entityType: EntityType,
                query: String,
                page: Int,
            ): List<TrackingEntitySearchResult> {
                if (shouldFail) error("network down")
                return emptyList()
            }
        }
        val vm = createVm("Dune", ScrobblerService.ANILIST, ContentType.NOVEL, service)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.error != null)
        assertTrue(vm.uiState.value.works.isEmpty())

        shouldFail = false
        vm.retry()
        advanceUntilIdle()
        assertNull(vm.uiState.value.error)
        assertEquals(listOf(recovered), vm.uiState.value.works)
    }

    @Test
    fun `clearSession and blank query reset entityFilter back to default`() = runTest(mainDispatcher) {
        val item = TrackingSiteItem(ScrobblerService.ANILIST, 1L, "Frieren")
        val service = fakeDiscoveryService(
            workPages = mapOf(Triple(ScrobblerService.ANILIST, ContentType.MANGA, 0) to listOf(item)),
        )
        val vm = createVm("Frieren", ScrobblerService.ANILIST, ContentType.MANGA, service)
        advanceUntilIdle()
        vm.selectEntityFilter(MetadataEntityFilter.CHARACTER)
        assertEquals(MetadataEntityFilter.CHARACTER, vm.uiState.value.entityFilter)

        // Clearing text back to blank must also reset entityFilter so the blank media selector stays visible.
        vm.onLiveQueryChanged("", debounceMs = 0L)
        assertEquals("", vm.uiState.value.query)
        assertEquals(MetadataEntityFilter.ALL, vm.uiState.value.entityFilter)
        assertTrue(vm.uiState.value.works.isEmpty())
    }

    @Test
    fun `concurrent retryEntity calls for character and person do not cancel or wedge each other`() = runTest(mainDispatcher) {
        var failEntities = true
        val charGate = CompletableDeferred<List<TrackingEntitySearchResult>>()
        val personGate = CompletableDeferred<List<TrackingEntitySearchResult>>()
        val work = TrackingSiteItem(ScrobblerService.ANILIST, 1L, "Berserk")
        val character = TrackingEntitySearchResult(ScrobblerService.ANILIST, EntityType.CHARACTER, 10L, "Guts")
        val person = TrackingEntitySearchResult(ScrobblerService.ANILIST, EntityType.PERSON, 20L, "Kentaro Miura")
        val service = object : TrackingSiteDiscoveryService by fakeDiscoveryService(
            workPages = mapOf(Triple(ScrobblerService.ANILIST, ContentType.MANGA, 0) to listOf(work)),
        ) {
            override suspend fun searchEntities(
                service: ScrobblerService,
                entityType: EntityType,
                query: String,
                page: Int,
            ): List<TrackingEntitySearchResult> {
                if (failEntities) error("temporary entity failure")
                return when (entityType) {
                    EntityType.CHARACTER -> charGate.await()
                    EntityType.PERSON -> personGate.await()
                    else -> emptyList()
                }
            }
        }
        val vm = createVm("Berserk", ScrobblerService.ANILIST, ContentType.MANGA, service)
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.charactersError)
        assertNotNull(vm.uiState.value.personsError)

        failEntities = false
        vm.retryEntity(MetadataEntityFilter.CHARACTER)
        vm.retryEntity(MetadataEntityFilter.PERSON)
        runCurrent()
        assertTrue(vm.uiState.value.charactersLoading)
        assertTrue(vm.uiState.value.personsLoading)

        personGate.complete(listOf(person))
        runCurrent()
        assertFalse(vm.uiState.value.personsLoading)
        assertTrue(vm.uiState.value.charactersLoading)

        charGate.complete(listOf(character))
        advanceUntilIdle()
        assertFalse(vm.uiState.value.charactersLoading)
        assertEquals(listOf(character), vm.uiState.value.characters)
        assertEquals(listOf(person), vm.uiState.value.persons)
    }

    @Test
    fun `MAL retryEntity keeps charactersHasMore false and clearSession cancels in-flight browse`() = runTest(mainDispatcher) {
        var failChar = true
        val malChar = TrackingEntitySearchResult(ScrobblerService.MAL, EntityType.CHARACTER, 99L, "Luffy")
        val browseGate = CompletableDeferred<List<TrackingSiteItem>>()
        val service = object : TrackingSiteDiscoveryService by fakeDiscoveryService(
            workPages = mapOf(Triple(ScrobblerService.MAL, ContentType.MANGA, 0) to listOf(TrackingSiteItem(ScrobblerService.MAL, 1L, "One Piece"))),
        ) {
            override suspend fun searchEntities(
                service: ScrobblerService,
                entityType: EntityType,
                query: String,
                page: Int,
            ): List<TrackingEntitySearchResult> {
                if (entityType == EntityType.CHARACTER && failChar) error("boom")
                return if (entityType == EntityType.CHARACTER) listOf(malChar) else emptyList()
            }

            override suspend fun getTrending(catalog: TrackingSiteCatalog): List<TrackingSiteItem> = browseGate.await()
        }
        val vm = createVm("One Piece", ScrobblerService.MAL, ContentType.MANGA, service)
        advanceUntilIdle()
        failChar = false
        vm.retryEntity(MetadataEntityFilter.CHARACTER)
        advanceUntilIdle()
        assertEquals(listOf(malChar), vm.uiState.value.characters)
        assertFalse(vm.uiState.value.charactersHasMore)

        vm.onLiveQueryChanged("", debounceMs = 0L)
        vm.loadBrowseIfNeeded()
        runCurrent()
        assertTrue(vm.uiState.value.isBrowseLoading)

        vm.clearSession()
        assertFalse(vm.uiState.value.isBrowseLoading)
        browseGate.complete(listOf(TrackingSiteItem(ScrobblerService.MAL, 2L, "Late Browse")))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.browseItems.isEmpty())
    }

    @Test
    fun `browse cache key partitions on global NSFW restriction`() = runTest(mainDispatcher) {
        val sfwItem = TrackingSiteItem(ScrobblerService.ANILIST, 100L, "SFW Manga")
        every { cacheRepository.readCategoryCacheInMemory(ScrobblerService.ANILIST, "al_manga_trending", false) } returns
            listOf(TrackingSiteItem(ScrobblerService.ANILIST, 99L, "Unrestricted Manga"))
        every { cacheRepository.readCategoryCacheInMemory(ScrobblerService.ANILIST, "al_manga_trending", true) } returns
            listOf(sfwItem)
        val service = fakeDiscoveryService()
        val vm = createVm("", ScrobblerService.ANILIST, ContentType.MANGA, service)
        vm.loadBrowseIfNeeded()
        assertEquals(listOf(99L), vm.uiState.value.browseItems.map { it.remoteId })

        nsfwDisabled = true
        vm.loadBrowseIfNeeded()
        assertEquals(listOf(100L), vm.uiState.value.browseItems.map { it.remoteId })
        verify(exactly = 1) { cacheRepository.readCategoryCacheInMemory(ScrobblerService.ANILIST, "al_manga_trending", true) }
    }

    @Test
    fun explicitSecondSearchCannotReuseClearedFirstRows() = runTest(mainDispatcher) {
        val site = ScrobblerService.TMDB
        val waitB = CompletableDeferred<Unit>()
        val discovery = object : TrackingSiteDiscoveryService by fakeDiscoveryService() {
            override suspend fun search(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
                val q = catalog.query.orEmpty()
                if (q == "oner") waitB.await()
                return listOf(TrackingSiteItem(site, q.hashCode().toLong(), q))
            }
        }
        val vm = createVm("", site, ContentType.VIDEO, discovery)
        vm.onLiveQueryChanged("one", debounceMs = 0L)
        advanceUntilIdle()
        assertEquals(listOf("one"), vm.uiState.value.works.map { it.title })
        vm.submitQuery("oner")
        runCurrent()
        vm.onLiveQueryChanged("one", debounceMs = 0L)
        waitB.complete(Unit)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isLoading)
        assertEquals(listOf("one"), vm.uiState.value.works.map { it.title }, "Previously settled query after explicit submission")
    }

    @Test
    fun `All shows loading and the section error when an empty Characters retry fails`() = runTest(mainDispatcher) {
        val site = ScrobblerService.ANILIST
        val finishRetry = CompletableDeferred<Unit>()
        val failure = IllegalStateException("Characters unavailable")
        var attempts = 0
        val svc = object : TrackingSiteDiscoveryService by fakeDiscoveryService() {
            override suspend fun searchEntities(
                service: ScrobblerService,
                entityType: EntityType,
                query: String,
                page: Int,
            ): List<TrackingEntitySearchResult> {
                if (entityType != EntityType.CHARACTER) return emptyList()
                return when (++attempts) {
                    1 -> throw failure
                    2 -> {
                        finishRetry.await()
                        throw failure
                    }

                    else -> emptyList()
                }
            }
        }
        val vm = createVm("book", site, ContentType.MANGA, svc)
        advanceUntilIdle()
        val initialState = vm.uiState.value
        assertEquals(failure.message, initialState.activeEntityError?.message)
        assertEquals(initialState.charactersError, initialState.activeEntityError)

        vm.selectEntityFilter(MetadataEntityFilter.CHARACTER)
        vm.retryEntity(MetadataEntityFilter.CHARACTER)
        runCurrent()
        vm.selectEntityFilter(MetadataEntityFilter.ALL)
        assertTrue(vm.uiState.value.activeEntityLoading)

        finishRetry.complete(Unit)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.activeEntityLoading)
        assertEquals(0, vm.uiState.value.activeItemCount)
        val state = vm.uiState.value
        assertEquals(failure.message, state.activeEntityError?.message)
        assertEquals(state.charactersError, state.activeEntityError)

        vm.retry()
        advanceUntilIdle()
        assertNull(vm.uiState.value.activeEntityError)
    }

    @Test
    fun retrySurvivesSlowerSibling() = runTest(mainDispatcher) {
        val site = ScrobblerService.ANILIST
        val work = TrackingSiteItem(site, 1L, "Book")
        val char = TrackingEntitySearchResult(site, EntityType.CHARACTER, 2L, "Character")
        val gate = CompletableDeferred<Unit>()
        var attempts = 0
        val svc = object : TrackingSiteDiscoveryService by fakeDiscoveryService() {
            override suspend fun search(catalog: TrackingSiteCatalog) = listOf(work)
            override suspend fun searchEntities(
                service: ScrobblerService,
                entityType: EntityType,
                query: String,
                page: Int,
            ): List<TrackingEntitySearchResult> {
                if (entityType == EntityType.CHARACTER) {
                    attempts += 1
                    if (attempts == 1) error("first call failed")
                    return listOf(char)
                }
                gate.await()
                return emptyList()
            }
        }
        val vm = createVm("book", site, ContentType.MANGA, svc)
        runCurrent()
        assertEquals(listOf(work), vm.uiState.value.works)
        assertNotNull(vm.uiState.value.charactersError)
        vm.retryEntity(MetadataEntityFilter.CHARACTER)
        runCurrent()
        assertEquals(listOf(char), vm.uiState.value.characters)
        assertNull(vm.uiState.value.charactersError)
        gate.complete(Unit)
        runCurrent()
        assertFalse(vm.uiState.value.isLoading)
        assertEquals(listOf(work), vm.uiState.value.works)
        assertEquals(listOf(char), vm.uiState.value.characters, "Retry succeeded before People completed")
        assertNull(vm.uiState.value.charactersError)
    }

    @Test
    fun `pending entity retry stays loading when slower sibling completes and cancels on query switch`() = runTest(mainDispatcher) {
        val site = ScrobblerService.ANILIST
        val work = TrackingSiteItem(site, 1L, "Book")
        val recoveredChar = TrackingEntitySearchResult(site, EntityType.CHARACTER, 2L, "Recovered")
        val retryGate = CompletableDeferred<List<TrackingEntitySearchResult>>()
        val personGate = CompletableDeferred<Unit>()
        var charAttempts = 0
        val svc = object : TrackingSiteDiscoveryService by fakeDiscoveryService() {
            override suspend fun search(catalog: TrackingSiteCatalog) = listOf(work)
            override suspend fun searchEntities(
                service: ScrobblerService,
                entityType: EntityType,
                query: String,
                page: Int,
            ): List<TrackingEntitySearchResult> {
                if (entityType == EntityType.CHARACTER) {
                    charAttempts += 1
                    if (charAttempts == 1) error("initial fail")
                    return retryGate.await()
                }
                personGate.await()
                return emptyList()
            }
        }
        val vm = createVm("book", site, ContentType.MANGA, svc)
        runCurrent()
        assertNotNull(vm.uiState.value.charactersError)

        vm.retryEntity(MetadataEntityFilter.CHARACTER)
        runCurrent()
        assertTrue(vm.uiState.value.charactersLoading)

        // People finishes while Characters retry is still pending: Characters must stay loading.
        personGate.complete(Unit)
        runCurrent()
        assertFalse(vm.uiState.value.isLoading)
        assertFalse(vm.uiState.value.personsLoading)
        assertTrue(vm.uiState.value.charactersLoading)

        retryGate.complete(listOf(recoveredChar))
        advanceUntilIdle()
        assertFalse(vm.uiState.value.charactersLoading)
        assertEquals(listOf(recoveredChar), vm.uiState.value.characters)
        assertNull(vm.uiState.value.charactersError)
    }

    @Test
    fun `MAL manga browse hides novel category and mixed cached novels`() = runTest(mainDispatcher) {
        val site = ScrobblerService.MAL
        val manga = TrackingSiteItem(site, 1L, "Manga", mediaType = "manga")
        val novel = TrackingSiteItem(site, 2L, "LN", mediaType = "light_novel")
        every { cacheRepository.readCategoryCacheInMemory(site, "manga_all", false) } returns listOf(novel, manga)
        val vm = createVm("", site, ContentType.MANGA, fakeDiscoveryService())
        vm.loadBrowseIfNeeded()
        advanceUntilIdle()
        assertEquals(listOf("manga_all"), vm.uiState.value.browseCategories.map { it.id })
        assertEquals(listOf(manga), vm.uiState.value.browseItems)
    }

    @Test
    fun `kitsu novel blank browse does not fall back to anime calendar and skips cache and trending`() = runTest(mainDispatcher) {
        val animeCalendarItem = TrackingSiteItem(ScrobblerService.KITSU, 10L, "Seasonal Anime")
        val novelSearchResult = TrackingSiteItem(ScrobblerService.KITSU, 20L, "Spice and Wolf LN")
        val trendingCalls = AtomicInteger(0)
        val capturedTrending = CopyOnWriteArrayList<TrackingSiteCatalog>()
        val capturedSearch = CopyOnWriteArrayList<TrackingSiteCatalog>()

        every { cacheRepository.readCategoryCacheInMemory(ScrobblerService.KITSU, "calendar", false) } returns
            listOf(animeCalendarItem)

        val delegate = fakeDiscoveryService(
            trendingByCategory = mapOf("calendar" to listOf(animeCalendarItem)),
            trendingCallCount = trendingCalls,
        )
        val svc = object : TrackingSiteDiscoveryService by delegate {
            override suspend fun getTrending(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
                capturedTrending += catalog
                return delegate.getTrending(catalog)
            }

            override suspend fun search(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
                capturedSearch += catalog
                return listOf(novelSearchResult)
            }
        }

        val vm = createVm("", ScrobblerService.KITSU, ContentType.NOVEL, svc)
        vm.loadBrowseIfNeeded()
        advanceUntilIdle()

        assertEquals(ContentType.NOVEL, vm.uiState.value.contentType)
        assertTrue(vm.uiState.value.browseCategories.isEmpty())
        assertNull(vm.uiState.value.selectedBrowseCategoryId)
        assertTrue(vm.uiState.value.browseItems.isEmpty())
        assertFalse(vm.uiState.value.isBrowseLoading)
        assertEquals(0, trendingCalls.get())
        assertTrue(capturedTrending.isEmpty())

        // Typing a novel title searches Kitsu with ContentType.NOVEL.
        vm.onLiveQueryChanged("Spice and Wolf", debounceMs = 0L)
        advanceUntilIdle()
        assertEquals(listOf(novelSearchResult), vm.uiState.value.works)
        assertEquals(ContentType.NOVEL, capturedSearch.last().contentType)

        // Switching back to Video restores calendar browse cleanly.
        vm.onLiveQueryChanged("", debounceMs = 0L)
        vm.selectContentType(ContentType.VIDEO)
        advanceUntilIdle()
        assertEquals("calendar", vm.uiState.value.selectedBrowseCategoryId)
        assertEquals(listOf(animeCalendarItem), vm.uiState.value.browseItems)
    }

    @Test
    fun `blank filtered browse clears keyword entities before the next keyword is typed`() = runTest(mainDispatcher) {
        val site = ScrobblerService.ANILIST
        val character = TrackingEntitySearchResult(site, EntityType.CHARACTER, 9L, "Old character")
        val person = TrackingEntitySearchResult(site, EntityType.PERSON, 10L, "Old person")
        val svc = object : TrackingSiteDiscoveryService by fakeDiscoveryService() {
            override suspend fun searchEntities(
                service: ScrobblerService,
                entityType: EntityType,
                query: String,
                page: Int,
            ): List<TrackingEntitySearchResult> = when {
                query != "old" -> emptyList()
                entityType == EntityType.CHARACTER -> listOf(character)
                else -> listOf(person)
            }
        }
        val vm = createVm("old", site, ContentType.MANGA, svc)
        vm.applyFilter(MetadataSearchFilter(sort = MetadataSortOption.SCORE))
        advanceUntilIdle()
        assertEquals(listOf(character), vm.uiState.value.characters)
        assertEquals(listOf(person), vm.uiState.value.persons)
        assertTrue(vm.uiState.value.charactersHasMore)
        assertTrue(vm.uiState.value.personsHasMore)

        vm.onLiveQueryChanged("", debounceMs = 0)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isFilteredBrowse)
        assertTrue(vm.uiState.value.characters.isEmpty())
        assertTrue(vm.uiState.value.persons.isEmpty())
        assertFalse(vm.uiState.value.charactersHasMore)
        assertFalse(vm.uiState.value.personsHasMore)

        vm.onLiveQueryChanged("unrelated", debounceMs = 500)
        runCurrent()
        assertEquals(MetadataEntityFilter.ALL, vm.uiState.value.entityFilter)
        assertEquals(0, vm.uiState.value.activeItemCount)
        advanceUntilIdle()
    }

    @Test
    fun `applyFilter triggers blank-query filtered browse and clearSession flushes filters`() = runTest(mainDispatcher) {
        val page0 = TrackingSiteItem(ScrobblerService.ANILIST, 1L, "Top Fantasy")
        val page1 = TrackingSiteItem(ScrobblerService.ANILIST, 2L, "Second Fantasy")
        val capturedFilters = CopyOnWriteArrayList<MetadataSearchFilter?>()
        val service = object : TrackingSiteDiscoveryService by fakeDiscoveryService() {
            override suspend fun search(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
                capturedFilters.add(catalog.metadataFilter)
                return if (catalog.page == 0) listOf(page0) else listOf(page1)
            }
        }
        val vm = createVm("", ScrobblerService.ANILIST, ContentType.MANGA, service)
        val filter = MetadataSearchFilter(sort = MetadataSortOption.SCORE, includedGenres = setOf("Fantasy"))

        vm.applyFilter(filter)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.isFilteredBrowse)
        assertEquals(listOf(page0), vm.uiState.value.works)
        assertEquals(filter, capturedFilters.last())

        vm.loadNextPage()
        advanceUntilIdle()
        assertEquals(listOf(page0, page1), vm.uiState.value.works)

        vm.clearSession()
        assertTrue(vm.uiState.value.filter.isEmpty)
        assertFalse(vm.uiState.value.isFilteredBrowse)
    }

    @Test
    fun `typing on blank-only filter provider coerces away unsupported keyword filters`() = runTest(mainDispatcher) {
        val kitsuItem = TrackingSiteItem(ScrobblerService.KITSU, 5L, "Kitsu Hit")
        val service = fakeDiscoveryService(
            workPages = mapOf(Triple(ScrobblerService.KITSU, ContentType.MANGA, 0) to listOf(kitsuItem)),
        )
        val vm = createVm("", ScrobblerService.KITSU, ContentType.MANGA, service)
        vm.applyFilter(MetadataSearchFilter(sort = MetadataSortOption.SCORE))
        advanceUntilIdle()
        assertEquals(MetadataSortOption.SCORE, vm.uiState.value.filter.sort)
        assertTrue(vm.uiState.value.filterCapabilities.hasAnyFilters)

        // Typing a keyword on Kitsu transitions capabilities to None and coerces Sort back to DEFAULT.
        vm.onLiveQueryChanged("frieren", debounceMs = 0L)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.filterCapabilities.hasAnyFilters)
        assertTrue(vm.uiState.value.filter.isEmpty)
        assertEquals(listOf(kitsuItem), vm.uiState.value.works)
        // Leaving blank filtered browse for keyword search must restore ALL entity filter.
        assertEquals(MetadataEntityFilter.ALL, vm.uiState.value.entityFilter)

        // Clearing the keyword brings the chosen filter back.
        vm.onLiveQueryChanged("", debounceMs = 0L)
        advanceUntilIdle()
        assertEquals(MetadataSortOption.SCORE, vm.uiState.value.filter.sort)
    }

    @Test
    fun `applyFilter from CHARACTER switches to WORK and selectContentType dropping filter resets state and loads browse`() = runTest(mainDispatcher) {
        val work1 = TrackingSiteItem(ScrobblerService.ANILIST, 1L, "Frieren")
        val char1 = TrackingEntitySearchResult(ScrobblerService.ANILIST, EntityType.CHARACTER, 10L, "Frieren")
        val malBrowse = TrackingSiteItem(ScrobblerService.MAL, 20L, "MAL Manga Browse")
        val delegate = fakeDiscoveryService(
            workPages = mapOf(
                Triple(ScrobblerService.ANILIST, ContentType.MANGA, 0) to listOf(work1),
                Triple(ScrobblerService.MAL, ContentType.VIDEO, 0) to listOf(TrackingSiteItem(ScrobblerService.MAL, 30L, "MAL Seasonal")),
            ),
            entityPages = mapOf(Triple(ScrobblerService.ANILIST, EntityType.CHARACTER, 0) to listOf(char1)),
            trendingByCategory = mapOf("manga_all" to listOf(malBrowse)),
        )
        val service = object : TrackingSiteDiscoveryService by delegate {
            override fun getFilterCapabilities(
                service: ScrobblerService,
                contentType: ContentType?,
                hasQuery: Boolean,
            ): MetadataFilterCapabilities = when (service) {
                ScrobblerService.MAL -> if (contentType == ContentType.VIDEO && !hasQuery) {
                    MetadataFilterCapabilities(supportsYear = true, supportsSeason = true, supportsBlankQueryFilter = true)
                } else {
                    MetadataFilterCapabilities.None
                }
                else -> delegate.getFilterCapabilities(service, contentType, hasQuery)
            }
        }

        val alVm = createVm("Frieren", ScrobblerService.ANILIST, ContentType.MANGA, service)
        advanceUntilIdle()
        alVm.selectEntityFilter(MetadataEntityFilter.CHARACTER)
        assertEquals(MetadataEntityFilter.CHARACTER, alVm.uiState.value.entityFilter)

        alVm.applyFilter(MetadataSearchFilter(includedGenres = setOf("Fantasy")))
        advanceUntilIdle()
        assertEquals(MetadataEntityFilter.WORK, alVm.uiState.value.entityFilter)

        val malVm = createVm("", ScrobblerService.MAL, ContentType.VIDEO, service)
        malVm.applyFilter(MetadataSearchFilter(year = 2025, season = MetadataSeason.FALL))
        advanceUntilIdle()
        assertEquals(MetadataEntityFilter.WORK, malVm.uiState.value.entityFilter)
        assertTrue(malVm.uiState.value.isFilteredBrowse)

        // Switching MAL Video -> Manga coerces seasonal filter to empty, resets entityFilter -> ALL, and loads browse.
        malVm.selectContentType(ContentType.MANGA)
        advanceUntilIdle()
        assertFalse(malVm.uiState.value.isFilteredBrowse)
        assertEquals(MetadataEntityFilter.ALL, malVm.uiState.value.entityFilter)
        assertFalse(malVm.uiState.value.isLoading)
        assertEquals(listOf(malBrowse), malVm.uiState.value.browseItems)
    }

    @Test
    fun `ensureFilterCatalogLoaded surfaces error on failure, retries cleanly, and clearSession cancels in-flight load`() = runTest(mainDispatcher) {
        var shouldFail = true
        val gate = CompletableDeferred<MetadataFilterCatalog>()
        val validCatalog = MetadataFilterCatalog(
            genres = listOf("Action", "Fantasy"),
            tags = listOf(MetadataTagOption("Isekai", "Theme-Fantasy")),
        )
        val service = object : TrackingSiteDiscoveryService by fakeDiscoveryService() {
            override suspend fun getFilterCatalog(service: ScrobblerService): MetadataFilterCatalog {
                if (shouldFail) error("catalog offline")
                return gate.await()
            }
        }
        val vm = createVm("", ScrobblerService.ANILIST, ContentType.MANGA, service)
        vm.ensureFilterCatalogLoaded()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.filterCatalogError)
        assertFalse(vm.uiState.value.isFilterCatalogLoading)
        assertTrue(vm.uiState.value.filterCatalog.isEmpty)

        // Retry starts loading; clearSession cancels in-flight job cleanly.
        shouldFail = false
        vm.ensureFilterCatalogLoaded()
        runCurrent()
        assertTrue(vm.uiState.value.isFilterCatalogLoading)
        assertFalse(vm.uiState.value.filterCatalogError)

        vm.clearSession()
        assertFalse(vm.uiState.value.isFilterCatalogLoading)
        assertFalse(vm.uiState.value.filterCatalogError)

        // Retry again after clearSession and complete successfully.
        vm.ensureFilterCatalogLoaded()
        runCurrent()
        gate.complete(validCatalog)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.filterCatalogError)
        assertEquals(validCatalog, vm.uiState.value.filterCatalog)
    }

    @Test
    fun `runtime KEY_DISABLE_NSFW toggle refreshes capabilities and coerces adult facets out of active filter`() = runTest(mainDispatcher) {
        val nsfwChanges = MutableSharedFlow<String?>(extraBufferCapacity = 4)
        every { appSettings.observe(AppSettings.KEY_DISABLE_NSFW) } returns nsfwChanges
        val catalog = MetadataFilterCatalog(
            genres = listOf("Action", "Hentai"),
            tags = listOf(
                MetadataTagOption("Isekai", "Theme"),
                MetadataTagOption("NSFWTag", "Sexual Content", isAdult = true),
            ),
        )
        val capturedFilters = CopyOnWriteArrayList<MetadataSearchFilter?>()
        val service = object : TrackingSiteDiscoveryService by fakeDiscoveryService() {
            override fun getFilterCapabilities(
                service: ScrobblerService,
                contentType: ContentType?,
                hasQuery: Boolean,
            ): MetadataFilterCapabilities = MetadataFilterCapabilities(
                supportsGenres = true,
                supportsExcludeGenres = true,
                supportsTags = true,
                supportsExcludeTags = true,
                supportsAdultVisibility = !nsfwDisabled,
                supportsAdultOnlyMode = !nsfwDisabled,
                supportsBlankQueryFilter = true,
            )

            override suspend fun getFilterCatalog(service: ScrobblerService): MetadataFilterCatalog = catalog

            override suspend fun search(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
                capturedFilters.add(catalog.metadataFilter)
                return listOf(TrackingSiteItem(ScrobblerService.ANILIST, 1L, "Result"))
            }
        }
        val vm = createVm("", ScrobblerService.ANILIST, ContentType.MANGA, service)
        vm.ensureFilterCatalogLoaded()
        advanceUntilIdle()

        vm.applyFilter(
            MetadataSearchFilter(
                includedGenres = setOf("Action", "Hentai"),
                includedTags = setOf("Isekai", "NSFWTag"),
                adultVisibility = MetadataAdultVisibility.INCLUDE_ALL,
            ),
        )
        advanceUntilIdle()
        assertEquals(MetadataAdultVisibility.INCLUDE_ALL, vm.uiState.value.filter.adultVisibility)
        assertTrue("Hentai" in vm.uiState.value.filter.includedGenres)
        assertTrue("NSFWTag" in vm.uiState.value.filter.includedTags)

        // Toggle global Hide NSFW ON at runtime.
        nsfwDisabled = true
        nsfwChanges.emit(AppSettings.KEY_DISABLE_NSFW)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.filterCapabilities.supportsAdultVisibility)
        assertEquals(MetadataSearchFilter().adultVisibility, vm.uiState.value.filter.adultVisibility)
        assertEquals(setOf("Action"), vm.uiState.value.filter.includedGenres)
        assertEquals(setOf("Isekai"), vm.uiState.value.filter.includedTags)
        assertTrue(capturedFilters.last()?.adultVisibility != MetadataAdultVisibility.ADULT_ONLY)
    }

    @Test
    fun `switching from Shikimori year-only Video filter to MAL clears incomplete filter and returns to browse while complete pair survives`() = runTest(mainDispatcher) {
        val shikiResult = TrackingSiteItem(ScrobblerService.SHIKIMORI, 1L, "Shiki 2020")
        val malBrowse = TrackingSiteItem(ScrobblerService.MAL, 2L, "MAL Top Anime")
        val malSeasonal = TrackingSiteItem(ScrobblerService.MAL, 3L, "MAL Fall 2020")
        val capturedSearches = CopyOnWriteArrayList<TrackingSiteCatalog>()
        val capturedTrending = CopyOnWriteArrayList<TrackingSiteCatalog>()

        val delegate = fakeDiscoveryService(
            trendingByCategory = mapOf("anime_all" to listOf(malBrowse)),
        )
        val svc = object : TrackingSiteDiscoveryService by delegate {
            override fun getCapabilities(service: ScrobblerService): TrackingSiteCapabilities {
                if (service == ScrobblerService.SHIKIMORI) {
                    return TrackingSiteCapabilities(
                        supportsDiscovery = true,
                        supportsTrending = true,
                        supportsSearch = true,
                        supportsDetails = true,
                        supportsStatusSync = false,
                        supportsManualBinding = false,
                        discoveryCategories = listOf(TrackingSiteCategory("shiki_anime_ranked", 0)),
                    )
                }
                return delegate.getCapabilities(service)
            }

            override fun getFilterCapabilities(
                service: ScrobblerService,
                contentType: ContentType?,
                hasQuery: Boolean,
            ): MetadataFilterCapabilities = when (service) {
                ScrobblerService.SHIKIMORI -> MetadataFilterCapabilities(
                    supportsYear = true,
                    supportsSeason = contentType == ContentType.VIDEO,
                    requiresYearForSeason = contentType == ContentType.VIDEO,
                    supportsBlankQueryFilter = true,
                )
                ScrobblerService.MAL -> if (contentType == ContentType.VIDEO && !hasQuery) {
                    MetadataFilterCapabilities(
                        supportsYear = true,
                        supportsSeason = true,
                        requiresYearForSeason = true,
                        requiresSeasonForYear = true,
                        supportsBlankQueryFilter = true,
                    )
                } else {
                    MetadataFilterCapabilities.None
                }
                else -> MetadataFilterCapabilities.None
            }

            override suspend fun search(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
                capturedSearches += catalog
                return when (catalog.service) {
                    ScrobblerService.SHIKIMORI -> listOf(shikiResult)
                    ScrobblerService.MAL -> listOf(malSeasonal)
                    else -> emptyList()
                }
            }

            override suspend fun getTrending(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
                capturedTrending += catalog
                return delegate.getTrending(catalog)
            }
        }

        // Start on Shikimori Video with exact year=2020, season=null.
        val vm = createVm("", ScrobblerService.SHIKIMORI, ContentType.VIDEO, svc)
        vm.applyFilter(MetadataSearchFilter(year = 2020, season = null))
        advanceUntilIdle()
        assertEquals(2020, vm.uiState.value.filter.year)
        assertNull(vm.uiState.value.filter.season)
        assertEquals(listOf(shikiResult), vm.uiState.value.works)

        // Switch to MAL: incomplete year-only filter is cleared and ordinary browse loads (no MAL filtered search).
        capturedSearches.clear()
        vm.selectService(ScrobblerService.MAL)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.filter.isEmpty)
        assertTrue(capturedSearches.isEmpty())
        assertEquals(listOf(malBrowse), vm.uiState.value.browseItems)

        // Switch back to Shikimori with a complete (year=2020, season=FALL) pair, then switch to MAL: pair survives!
        vm.selectService(ScrobblerService.SHIKIMORI)
        vm.applyFilter(MetadataSearchFilter(year = 2020, season = MetadataSeason.FALL))
        advanceUntilIdle()
        capturedSearches.clear()

        vm.selectService(ScrobblerService.MAL)
        advanceUntilIdle()
        assertEquals(2020, vm.uiState.value.filter.year)
        assertEquals(MetadataSeason.FALL, vm.uiState.value.filter.season)
        assertEquals(1, capturedSearches.size)
        assertEquals(2020, capturedSearches.single().metadataFilter?.year)
        assertEquals(MetadataSeason.FALL, capturedSearches.single().metadataFilter?.season)
        assertEquals(listOf(malSeasonal), vm.uiState.value.works)
    }
}
