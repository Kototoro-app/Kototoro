package org.skepsun.kototoro.tracking.discovery.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.anilist.data.AniListRepository
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService

class MetadataSearchFilterTest {

    @Test
    fun `default filter is empty and counts each active facet`() {
        val empty = MetadataSearchFilter()
        assertTrue(empty.isEmpty)
        assertEquals(0, empty.activeCount)

        val populated = MetadataSearchFilter(
            sort = MetadataSortOption.SCORE,
            includedGenres = setOf("Fantasy", "Adventure"),
            excludedGenres = setOf("Horror"),
            includedTags = setOf("Female Protagonist"),
            formats = setOf(MetadataMediaFormat.MANGA),
            statuses = setOf(MetadataPublishingStatus.RELEASING),
            countryOfOrigin = MetadataCountry.JP,
            yearMin = 2020,
            yearMax = 2026,
            adultVisibility = MetadataAdultVisibility.INCLUDE_ALL,
        )
        assertFalse(populated.isEmpty)
        // sort(1) + genres(3) + tags(1) + formats(1) + statuses(1) + country(1) + yearRange(1) + adult(1) = 10
        assertEquals(10, populated.activeCount)
    }

    @Test
    fun `coerceFor strips unsupported facets when switching to a limited provider`() {
        val full = MetadataSearchFilter(
            sort = MetadataSortOption.SCORE,
            includedGenres = setOf("Action"),
            includedTags = setOf("Isekai"),
            formats = setOf(MetadataMediaFormat.MANGA, MetadataMediaFormat.TV),
            statuses = setOf(MetadataPublishingStatus.RELEASING),
            countryOfOrigin = MetadataCountry.JP,
            year = 2024,
            chaptersMin = 10,
            adultVisibility = MetadataAdultVisibility.ADULT_ONLY,
            myListFilter = MetadataMyListFilter.HIDE_MY_LIST,
        )
        val limitedCaps = MetadataFilterCapabilities(
            supportedSorts = listOf(MetadataSortOption.DEFAULT, MetadataSortOption.SCORE),
            supportedFormats = listOf(MetadataMediaFormat.TV, MetadataMediaFormat.MOVIE),
            supportsYear = true,
            supportsAdultVisibility = true,
            supportsAdultOnlyMode = false,
        )

        val coerced = full.coerceFor(limitedCaps, ContentType.VIDEO)

        assertEquals(MetadataSortOption.SCORE, coerced.sort)
        assertTrue(coerced.includedGenres.isEmpty())
        assertTrue(coerced.includedTags.isEmpty())
        assertEquals(setOf(MetadataMediaFormat.TV), coerced.formats)
        assertTrue(coerced.statuses.isEmpty())
        assertNull(coerced.countryOfOrigin)
        assertEquals(2024, coerced.year)
        assertNull(coerced.chaptersMin)
        assertEquals(MetadataAdultVisibility.INCLUDE_ALL, coerced.adultVisibility)
        assertEquals(MetadataMyListFilter.ALL, coerced.myListFilter)
    }

    @Test
    fun `displayCardMetaText shows only status and start year without cramped chapter or date`() {
        val structured = TrackingSiteItem(
            service = ScrobblerService.ANILIST,
            remoteId = 1L,
            title = "Sousou no Frieren",
            progressText = "CH 138",
            updatedAtText = "2024-03-12",
            subtitle = "MANGA · 2020 · Releasing",
            mediaType = "MANGA",
            status = "Releasing",
            startYear = 2020,
        )
        assertEquals("Releasing · 2020", structured.displayCardMetaText())
        assertEquals(ContentType.MANGA, structured.resolveCardContentType())

        val legacyCached = TrackingSiteItem(
            service = ScrobblerService.ANILIST,
            remoteId = 2L,
            title = "Omniscient Reader",
            progressText = "CH 210",
            updatedAtText = "2024-09-01",
            subtitle = "MANGA · 2020 · Finished",
        )
        assertEquals("Finished · 2020", legacyCached.displayCardMetaText())
        assertEquals(ContentType.MANGA, legacyCached.resolveCardContentType())

        val novelItem = TrackingSiteItem(
            service = ScrobblerService.ANILIST,
            remoteId = 3L,
            title = "Mushoku Tensei",
            mediaType = "NOVEL",
            status = "Finished",
            startYear = 2014,
        )
        assertEquals("Finished · 2014", novelItem.displayCardMetaText())
        assertEquals(ContentType.NOVEL, novelItem.resolveCardContentType())

        val animeItem = TrackingSiteItem(
            service = ScrobblerService.ANILIST,
            remoteId = 4L,
            title = "Frieren",
            mediaType = "TV",
            status = "Finished",
            startYear = 2023,
        )
        assertEquals("Finished · 2023", animeItem.displayCardMetaText())
        assertEquals(ContentType.VIDEO, animeItem.resolveCardContentType())
    }

    @Test
    fun `coerceFor enforces single status when provider disables supportsMultipleStatuses`() {
        val caps = MetadataFilterCapabilities(
            supportedStatuses = listOf(MetadataPublishingStatus.RELEASING, MetadataPublishingStatus.FINISHED),
            supportsMultipleStatuses = false,
        )
        val filter = MetadataSearchFilter(
            statuses = linkedSetOf(MetadataPublishingStatus.RELEASING, MetadataPublishingStatus.FINISHED),
        )
        val coerced = filter.coerceFor(caps, ContentType.MANGA)
        assertEquals(setOf(MetadataPublishingStatus.RELEASING), coerced.statuses)
    }

    @Test
    fun `AniList buildSearchMediaArgs honors adult visibility, combined All sort, seasonYear rule, and zero min bounds`() {
        val defaultHideArgs = AniListRepository.buildSearchMediaArgs(
            query = "frieren",
            mediaType = "MANGA",
            formats = listOf("MANGA", "ONE_SHOT"),
            filter = null,
            adultVisibility = MetadataAdultVisibility.HIDE,
            isAuthorized = false,
        )
        assertTrue(defaultHideArgs.contains("isAdult: false"), defaultHideArgs)
        assertTrue(defaultHideArgs.contains("sort: SEARCH_MATCH"), defaultHideArgs)

        val combinedAllArgs = AniListRepository.buildSearchMediaArgs(
            query = null,
            mediaType = null,
            formats = null,
            filter = MetadataSearchFilter(sort = MetadataSortOption.SCORE, adultVisibility = MetadataAdultVisibility.INCLUDE_ALL),
            adultVisibility = MetadataAdultVisibility.INCLUDE_ALL,
            isAuthorized = false,
        )
        assertFalse(combinedAllArgs.contains("type:"), combinedAllArgs)
        assertFalse(combinedAllArgs.contains("isAdult:"), combinedAllArgs)
        assertTrue(combinedAllArgs.contains("sort: SCORE_DESC"), combinedAllArgs)

        val animeYearNoSeason = AniListRepository.buildSearchMediaArgs(
            query = null,
            mediaType = "ANIME",
            formats = null,
            filter = MetadataSearchFilter(year = 2024),
            adultVisibility = MetadataAdultVisibility.HIDE,
            isAuthorized = false,
        )
        assertFalse(animeYearNoSeason.contains("seasonYear:"), animeYearNoSeason)
        assertTrue(animeYearNoSeason.contains("startDate_greater: 20231231"), animeYearNoSeason)
        assertTrue(animeYearNoSeason.contains("startDate_lesser: 20250000"), animeYearNoSeason)

        val yearRangeArgs = AniListRepository.buildSearchMediaArgs(
            query = null,
            mediaType = "MANGA",
            formats = null,
            filter = MetadataSearchFilter(yearMin = 2020, yearMax = 2024),
            adultVisibility = MetadataAdultVisibility.HIDE,
            isAuthorized = false,
        )
        assertTrue(yearRangeArgs.contains("startDate_greater: 20191231"), yearRangeArgs)
        assertTrue(yearRangeArgs.contains("startDate_lesser: 20250000"), yearRangeArgs)

        val animeYearWithSeason = AniListRepository.buildSearchMediaArgs(
            query = null,
            mediaType = "ANIME",
            formats = null,
            filter = MetadataSearchFilter(year = 2024, season = MetadataSeason.SPRING),
            adultVisibility = MetadataAdultVisibility.HIDE,
            isAuthorized = false,
        )
        assertTrue(animeYearWithSeason.contains("season: SPRING"), animeYearWithSeason)
        assertTrue(animeYearWithSeason.contains("seasonYear: 2024"), animeYearWithSeason)

        val zeroMinArgs = AniListRepository.buildSearchMediaArgs(
            query = null,
            mediaType = "MANGA",
            formats = null,
            filter = MetadataSearchFilter(chaptersMin = 0, chaptersMax = 50),
            adultVisibility = MetadataAdultVisibility.HIDE,
            isAuthorized = false,
        )
        assertFalse(zeroMinArgs.contains("chapters_greater:"), zeroMinArgs)
        assertTrue(zeroMinArgs.contains("chapters_lesser: 51"), zeroMinArgs)
    }

    @Test
    fun `coerceFor isolates Manga vs Novel formats, strips Hentai and adult tags on HIDE, and normalizes ranges`() {
        val fullCaps = MetadataFilterCapabilities(
            supportsGenres = true,
            supportsExcludeGenres = true,
            supportsTags = true,
            supportsExcludeTags = true,
            supportsMinimumTagRank = true,
            supportedFormats = MetadataMediaFormat.entries,
            supportsYear = true,
            supportsYearRange = true,
            supportsChaptersRange = true,
            supportsVolumesRange = true,
            supportsEpisodesRange = true,
            supportsAdultVisibility = true,
            supportsAdultOnlyMode = true,
        )

        val mangaFilter = MetadataSearchFilter(
            formats = setOf(MetadataMediaFormat.MANGA, MetadataMediaFormat.ONE_SHOT, MetadataMediaFormat.NOVEL, MetadataMediaFormat.TV),
            includedGenres = setOf("Fantasy", "Hentai"),
            excludedGenres = setOf("hentai", "Horror"),
            includedTags = setOf("Isekai", "AdultTag"),
            excludedTags = setOf("AdultTag"),
            minimumTagRank = 60,
            year = 2024,
            yearMin = 2020,
            yearMax = 2026,
            chaptersMin = 100,
            chaptersMax = 20,
            volumesMin = 10,
            volumesMax = 2,
            adultVisibility = MetadataAdultVisibility.HIDE,
        )
        val coercedManga = mangaFilter.coerceFor(fullCaps, ContentType.MANGA, adultTagNames = setOf("AdultTag"))
        assertEquals(setOf(MetadataMediaFormat.MANGA, MetadataMediaFormat.ONE_SHOT), coercedManga.formats)
        assertEquals(setOf("Fantasy"), coercedManga.includedGenres)
        assertEquals(setOf("Horror"), coercedManga.excludedGenres)
        assertEquals(setOf("Isekai"), coercedManga.includedTags)
        assertTrue(coercedManga.excludedTags.isEmpty())
        assertEquals(60, coercedManga.minimumTagRank)
        assertEquals(2024, coercedManga.year)
        assertNull(coercedManga.yearMin)
        assertNull(coercedManga.yearMax)
        assertEquals(20, coercedManga.chaptersMin)
        assertEquals(100, coercedManga.chaptersMax)
        assertEquals(2, coercedManga.volumesMin)
        assertEquals(10, coercedManga.volumesMax)

        // Novel isolates to NOVEL only, and resetting tags resets minimumTagRank to default.
        val novelFilter = MetadataSearchFilter(
            formats = setOf(MetadataMediaFormat.MANGA, MetadataMediaFormat.NOVEL),
            includedTags = setOf("AdultTag"),
            minimumTagRank = 75,
            yearMin = 2025,
            yearMax = 2020,
            adultVisibility = MetadataAdultVisibility.HIDE,
        )
        val coercedNovel = novelFilter.coerceFor(fullCaps, ContentType.NOVEL, adultTagNames = setOf("AdultTag"))
        assertEquals(setOf(MetadataMediaFormat.NOVEL), coercedNovel.formats)
        assertTrue(coercedNovel.includedTags.isEmpty())
        assertEquals(MetadataSearchFilter.DEFAULT_MIN_TAG_RANK, coercedNovel.minimumTagRank)
        assertEquals(2020, coercedNovel.yearMin)
        assertEquals(2025, coercedNovel.yearMax)

        // When adultVisibility is INCLUDE_ALL, Hentai and adult tags are retained.
        val adultAllowed = mangaFilter.copy(adultVisibility = MetadataAdultVisibility.INCLUDE_ALL)
            .coerceFor(fullCaps, ContentType.MANGA, adultTagNames = setOf("AdultTag"))
        assertTrue("Hentai" in adultAllowed.includedGenres)
        assertTrue("AdultTag" in adultAllowed.includedTags)
    }

    @Test
    fun `coerceFor enforces paired year and season requirements for MAL and Shikimori`() {
        val malCaps = MetadataFilterCapabilities(
            supportsYear = true,
            supportsSeason = true,
            requiresYearForSeason = true,
            requiresSeasonForYear = true,
            supportsBlankQueryFilter = true,
        )
        val shikiVideoCaps = MetadataFilterCapabilities(
            supportsYear = true,
            supportsSeason = true,
            requiresYearForSeason = true,
            requiresSeasonForYear = false,
            supportsBlankQueryFilter = true,
        )

        // MAL clears year-only and season-only selections instead of silently fabricating a season/year.
        val yearOnlyToMal = MetadataSearchFilter(year = 2020).coerceFor(malCaps, ContentType.VIDEO)
        assertNull(yearOnlyToMal.year)
        assertNull(yearOnlyToMal.season)
        assertTrue(yearOnlyToMal.isEmpty)

        val seasonOnlyToMal = MetadataSearchFilter(season = MetadataSeason.FALL).coerceFor(malCaps, ContentType.VIDEO)
        assertNull(seasonOnlyToMal.year)
        assertNull(seasonOnlyToMal.season)
        assertTrue(seasonOnlyToMal.isEmpty)

        // MAL preserves a complete (year, season) pair.
        val completeToMal = MetadataSearchFilter(year = 2020, season = MetadataSeason.FALL)
            .coerceFor(malCaps, ContentType.VIDEO)
        assertEquals(2020, completeToMal.year)
        assertEquals(MetadataSeason.FALL, completeToMal.season)

        // Shikimori preserves year-only selections, but clears season-only selections.
        val yearOnlyToShiki = MetadataSearchFilter(year = 2020).coerceFor(shikiVideoCaps, ContentType.VIDEO)
        assertEquals(2020, yearOnlyToShiki.year)
        assertNull(yearOnlyToShiki.season)

        val seasonOnlyToShiki = MetadataSearchFilter(season = MetadataSeason.SPRING)
            .coerceFor(shikiVideoCaps, ContentType.VIDEO)
        assertNull(seasonOnlyToShiki.year)
        assertNull(seasonOnlyToShiki.season)
    }
}
