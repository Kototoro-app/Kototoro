package org.skepsun.kototoro.pure

import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.jsonsource.JsonContentSource
import org.skepsun.kototoro.core.model.ContentSource
import org.skepsun.kototoro.core.model.GlobalTagBlacklist
import org.skepsun.kototoro.core.model.LocalMangaSource
import org.skepsun.kototoro.core.model.LocalNovelSource
import org.skepsun.kototoro.core.model.LocalVideoSource
import org.skepsun.kototoro.core.model.UnknownContentSource
import org.skepsun.kototoro.core.parser.external.ExternalContentSource
import org.skepsun.kototoro.explore.domain.PureBrowseHomePolicy
import org.skepsun.kototoro.explore.ui.PureLocalRecommendationItem
import org.skepsun.kototoro.explore.ui.buildPureLocalHeroEntries
import org.skepsun.kototoro.history.domain.model.ContentWithHistory
import org.skepsun.kototoro.mihon.model.MihonMangaSource
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentRating
import org.skepsun.kototoro.parsers.model.ContentSource as ParserContentSource
import org.skepsun.kototoro.parsers.model.ContentTag
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.suggestions.domain.SuggestionDirection
import org.skepsun.kototoro.tracker.domain.model.ContentTracking

class PureLocalRecommendationsTest {

    @Test
    fun `pure recommendations exclude already-favorited manga, non-manga, non-JAR-Mihon, disabled, NSFW, and blacklisted`() {
        val mihonSource = mockMihonSource("MIHON_1001", isNsfw = false)
        val mihonNsfwSource = mockMihonSource("MIHON_1002", isNsfw = true)
        val jarMangaSource = ContentSource("MANGADEX", ContentType.MANGA)
        val disabledJarSource = ContentSource("DISABLED_MANGA_SRC", ContentType.MANGA)
        val novelSource = ContentSource("NOVEL_SRC", ContentType.NOVEL)
        val videoSource = ContentSource("VIDEO_SRC", ContentType.VIDEO)
        val jsonLegadoManga = ContentSource("JSON_LEGADO_M_1", ContentType.MANGA)
        val aniyomiSource = ContentSource("ANIYOMI_99", ContentType.VIDEO)
        val ireaderSource = ContentSource("IREADER_55", ContentType.NOVEL)
        val cloudstreamSource = ContentSource("CLOUDSTREAM_77", ContentType.VIDEO)
        val tsundokuSource = ContentSource("TSUNDOKU_88", ContentType.NOVEL)
        val trackingSource = ContentSource("TRACKING_BANGUMI", ContentType.MANGA)

        val goreTag = ContentTag("Gore", "gore", jarMangaSource)
        val fantasyTag = ContentTag("Fantasy", "fantasy", jarMangaSource)

        val candidates = listOf(
            sampleContent(1L, mihonSource, tags = setOf(fantasyTag)), // valid unread Mihon manga
            sampleContent(2L, jarMangaSource, tags = setOf(fantasyTag)), // valid unread JAR manga
            sampleContent(2L, jarMangaSource, tags = setOf(fantasyTag)), // duplicate id
            sampleContent(3L, jarMangaSource, tags = setOf(fantasyTag)), // already favorited -> MUST exclude
            sampleContent(4L, disabledJarSource), // disabled source -> exclude
            sampleContent(5L, mihonNsfwSource, contentRating = ContentRating.ADULT), // NSFW -> exclude when disabled
            sampleContent(6L, jarMangaSource, tags = setOf(goreTag)), // blacklisted tag -> exclude
            sampleContent(7L, LocalMangaSource), // local source -> exclude
            sampleContent(8L, novelSource), // novel -> exclude
            sampleContent(9L, videoSource), // video -> exclude
            sampleContent(10L, jsonLegadoManga), // JSON Legado -> exclude
            sampleContent(11L, aniyomiSource), // Aniyomi -> exclude
            sampleContent(12L, ireaderSource), // IReader -> exclude
            sampleContent(13L, cloudstreamSource), // Cloudstream -> exclude
            sampleContent(14L, tsundokuSource), // Tsundoku -> exclude
            sampleContent(15L, trackingSource), // Tracking source -> exclude
        )

        val enabledOnline = setOf(mihonSource.name, mihonNsfwSource.name, jarMangaSource.name)
        val blacklist = GlobalTagBlacklist(setOf("gore"))

        val sfwFiltered = PureBrowseHomePolicy.filterPureRecommendations(
            suggestions = candidates,
            favouriteIds = setOf(3L),
            enabledOnlineSourceNames = enabledOnline,
            isNsfwDisabled = true,
            blacklist = blacklist,
        )
        assertEquals(listOf(1L, 2L), sfwFiltered.map { it.id })
        assertFalse(sfwFiltered.any { it.id == 3L }, "Already-favorited manga must never appear in recommendations")

        val adultAllowed = PureBrowseHomePolicy.filterPureRecommendations(
            suggestions = candidates,
            favouriteIds = setOf(3L),
            enabledOnlineSourceNames = enabledOnline,
            isNsfwDisabled = false,
            blacklist = blacklist,
        )
        assertEquals(listOf(1L, 2L, 5L), adultAllowed.map { it.id })
    }

    @Test
    fun `local hero round-robin interleaves updates, continue reading, and real unread recommendations`() {
        val jarSource = ContentSource("MANGADEX", ContentType.MANGA)
        val update1 = ContentTracking(
            anchorMangaId = 10L,
            entityId = null,
            preferredLocalMangaId = null,
            manga = sampleContent(10L, jarSource),
            lastChapterId = 100L,
            lastCheck = java.time.Instant.ofEpochMilli(1000L),
            lastChapterDate = java.time.Instant.ofEpochMilli(1000L),
            newChapters = 3,
        )
        val hist1 = ContentWithHistory(
            manga = sampleContent(20L, jarSource),
            history = mockk(relaxed = true) {
                every { percent } returns 0.45f
            },
            entityId = null,
            preferredLocalMangaId = null,
        )
        val recUnread1 = PureLocalRecommendationItem(
            content = sampleContent(30L, jarSource),
            direction = SuggestionDirection.TASTE,
            reasonText = "根据「奇幻」推荐",
        )
        val recAlreadyFav = PureLocalRecommendationItem(
            content = sampleContent(40L, jarSource),
            direction = SuggestionDirection.POPULAR,
            reasonText = "热门作品",
        )
        val recAlreadyRead = PureLocalRecommendationItem(
            content = sampleContent(20L, jarSource),
            direction = SuggestionDirection.NEW,
            reasonText = "新上作品",
        )
        val recUnread2 = PureLocalRecommendationItem(
            content = sampleContent(31L, jarSource),
            direction = SuggestionDirection.EXPLORE,
            reasonText = "探索新题材",
        )

        val hero = buildPureLocalHeroEntries(
            history = listOf(hist1),
            updates = listOf(update1),
            recommendations = listOf(recUnread1, recAlreadyFav, recAlreadyRead, recUnread2),
            favouriteIds = setOf(40L),
            historyIds = setOf(20L),
            limit = PureBrowseHomePolicy.HERO_CAROUSEL_LIMIT,
        )

        assertEquals(listOf(10L, 20L, 30L, 31L), hero.map { it.content.id })
        val recEntries = hero.filter { it.isRecommendation }
        assertEquals(listOf(30L, 31L), recEntries.map { it.content.id })
        assertTrue(recEntries.all { !it.resumable })
        assertEquals("根据「奇幻」推荐", recEntries[0].recommendationReason)
        assertFalse(hero.any { it.content.id == 40L })
    }

    @Test
    fun `SuggestionsWorker Pure source filter keeps only online JAR and Mihon manga sources`() {
        val mihon = mockMihonSource("MIHON_1", isNsfw = false)
        val jarManga = ContentSource("MANGADEX", ContentType.MANGA)
        val jarManhwa = ContentSource("MANHWA_SRC", ContentType.MANHWA)
        val jarNovel = ContentSource("NOVEL_JAR", ContentType.NOVEL)
        val jarVideo = ContentSource("VIDEO_JAR", ContentType.VIDEO)
        val jsonWrapper = mockk<JsonContentSource>(relaxed = true) {
            every { name } returns "JSON_LEGADO_M_42"
            every { contentType } returns ContentType.MANGA
        }
        val aniyomiSource = ContentSource("ANIYOMI_1", ContentType.VIDEO)
        val ireaderSource = ContentSource("IREADER_1", ContentType.NOVEL)
        val cloudstreamSource = ContentSource("CLOUDSTREAM_1", ContentType.VIDEO)
        val external = ExternalContentSource("com.example.ext", "auth")

        val allSources: List<ParserContentSource> = listOf(
            mihon,
            jarManga,
            jarManhwa,
            jarNovel,
            jarVideo,
            LocalMangaSource,
            LocalNovelSource,
            LocalVideoSource,
            UnknownContentSource,
            jsonWrapper,
            aniyomiSource,
            ireaderSource,
            cloudstreamSource,
            external,
            ContentSource("TSUNDOKU_1", ContentType.NOVEL),
            ContentSource("TRACKING_MAL", ContentType.MANGA),
        )

        val pureSources = PureBrowseHomePolicy.filterPureSuggestionSources(allSources, isPure = true)
        assertEquals(listOf("MIHON_1", "MANGADEX", "MANHWA_SRC"), pureSources.map { it.name })

        // Standard mode leaves the full list intact
        val standardSources = PureBrowseHomePolicy.filterPureSuggestionSources(allSources, isPure = false)
        assertEquals(allSources.size, standardSources.size)
    }

    @Test
    fun `auto-trigger guard fires exactly once when empty with enabled sources and library signal`() {
        assertTrue(
            PureBrowseHomePolicy.shouldAutoTriggerSuggestions(
                isInitialized = true,
                alreadyAutoTriggered = false,
                suggestionsEmpty = true,
                isWorkerRunning = false,
                hasEnabledOnlineMangaSources = true,
                hasLibrarySignal = true,
            ),
        )
        assertFalse(
            PureBrowseHomePolicy.shouldAutoTriggerSuggestions(
                isInitialized = false,
                alreadyAutoTriggered = false,
                suggestionsEmpty = true,
                isWorkerRunning = false,
                hasEnabledOnlineMangaSources = true,
                hasLibrarySignal = true,
            ),
        )
        assertFalse(
            PureBrowseHomePolicy.shouldAutoTriggerSuggestions(
                isInitialized = true,
                alreadyAutoTriggered = true,
                suggestionsEmpty = true,
                isWorkerRunning = false,
                hasEnabledOnlineMangaSources = true,
                hasLibrarySignal = true,
            ),
        )
        assertFalse(
            PureBrowseHomePolicy.shouldAutoTriggerSuggestions(
                isInitialized = true,
                alreadyAutoTriggered = false,
                suggestionsEmpty = false,
                isWorkerRunning = false,
                hasEnabledOnlineMangaSources = true,
                hasLibrarySignal = true,
            ),
        )
        assertFalse(
            PureBrowseHomePolicy.shouldAutoTriggerSuggestions(
                isInitialized = true,
                alreadyAutoTriggered = false,
                suggestionsEmpty = true,
                isWorkerRunning = true,
                hasEnabledOnlineMangaSources = true,
                hasLibrarySignal = true,
            ),
        )
        assertFalse(
            PureBrowseHomePolicy.shouldAutoTriggerSuggestions(
                isInitialized = true,
                alreadyAutoTriggered = false,
                suggestionsEmpty = true,
                isWorkerRunning = false,
                hasEnabledOnlineMangaSources = false,
                hasLibrarySignal = true,
            ),
        )
        assertFalse(
            PureBrowseHomePolicy.shouldAutoTriggerSuggestions(
                isInitialized = true,
                alreadyAutoTriggered = false,
                suggestionsEmpty = true,
                isWorkerRunning = false,
                hasEnabledOnlineMangaSources = true,
                hasLibrarySignal = false,
            ),
        )
    }

    @Test
    fun `rotation window rotates cached suggestion batches cleanly`() {
        val pool = (1..24).toList()
        assertEquals((1..12).toList(), PureBrowseHomePolicy.rotateSuggestionsWindow(pool, rotationStep = 0, limit = 12))
        assertEquals((7..18).toList(), PureBrowseHomePolicy.rotateSuggestionsWindow(pool, rotationStep = 1, limit = 12))
        assertEquals((13..24).toList(), PureBrowseHomePolicy.rotateSuggestionsWindow(pool, rotationStep = 2, limit = 12))
        // Small list stays intact without duplication
        assertEquals(listOf(1, 2, 3), PureBrowseHomePolicy.rotateSuggestionsWindow(listOf(1, 2, 3), rotationStep = 3, limit = 12))
    }

    private fun mockMihonSource(sourceName: String, isNsfw: Boolean): MihonMangaSource =
        mockk(relaxed = true) {
            every { name } returns sourceName
            every { this@mockk.isNsfw } returns isNsfw
            every { contentType } returns if (isNsfw) ContentType.HENTAI_MANGA else ContentType.MANGA
        }

    private fun sampleContent(
        id: Long,
        source: ParserContentSource,
        contentRating: ContentRating? = null,
        tags: Set<ContentTag> = emptySet(),
    ): Content = Content(
        id = id,
        title = "Manga $id",
        altTitles = emptySet(),
        url = "https://example.com/manga/$id",
        publicUrl = "https://example.com/manga/$id",
        rating = 0.85f,
        contentRating = contentRating,
        coverUrl = null,
        tags = tags,
        state = null,
        authors = emptySet(),
        source = source,
    )
}
