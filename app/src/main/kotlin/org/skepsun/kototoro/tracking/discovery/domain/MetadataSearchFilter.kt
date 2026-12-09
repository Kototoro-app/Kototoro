package org.skepsun.kototoro.tracking.discovery.domain

import org.skepsun.kototoro.parsers.model.ContentType

enum class MetadataSortOption {
    DEFAULT,
    TRENDING,
    POPULARITY,
    SCORE,
    FAVOURITES,
    NEWEST,
    UPDATED,
    TITLE,
}

enum class MetadataMediaFormat(val isVideo: Boolean) {
    MANGA(false),
    ONE_SHOT(false),
    NOVEL(false),
    TV(true),
    TV_SHORT(true),
    MOVIE(true),
    SPECIAL(true),
    OVA(true),
    ONA(true),
    MUSIC(true),
}

enum class MetadataPublishingStatus {
    RELEASING,
    FINISHED,
    NOT_YET_RELEASED,
    HIATUS,
    CANCELLED,
}

enum class MetadataCountry(val isoCode: String) {
    JP("JP"),
    KR("KR"),
    CN("CN"),
    TW("TW"),
}

enum class MetadataSeason {
    WINTER,
    SPRING,
    SUMMER,
    FALL,
}

enum class MetadataSourceMaterial {
    ORIGINAL,
    MANGA,
    LIGHT_NOVEL,
    WEB_NOVEL,
    NOVEL,
    VISUAL_NOVEL,
    VIDEO_GAME,
    DOUJINSHI,
    ANIME,
    COMIC,
    OTHER,
}

enum class MetadataAdultVisibility {
    HIDE,
    INCLUDE_ALL,
    ADULT_ONLY,
}

enum class MetadataMyListFilter {
    ALL,
    HIDE_MY_LIST,
    ONLY_MY_LIST,
}

data class MetadataTagOption(
    val name: String,
    val category: String,
    val description: String? = null,
    val isAdult: Boolean = false,
)

data class MetadataFilterCatalog(
    val genres: List<String> = emptyList(),
    val tags: List<MetadataTagOption> = emptyList(),
) {
    val isEmpty: Boolean
        get() = genres.isEmpty() && tags.isEmpty()
}

data class MetadataFilterCapabilities(
    val supportedSorts: List<MetadataSortOption> = emptyList(),
    val supportsGenres: Boolean = false,
    val supportsExcludeGenres: Boolean = false,
    val supportsTags: Boolean = false,
    val supportsExcludeTags: Boolean = false,
    val supportsMinimumTagRank: Boolean = false,
    val supportedFormats: List<MetadataMediaFormat> = emptyList(),
    val supportedStatuses: List<MetadataPublishingStatus> = emptyList(),
    val supportsMultipleStatuses: Boolean = true,
    val supportedCountries: List<MetadataCountry> = emptyList(),
    val supportsYear: Boolean = false,
    val supportsYearRange: Boolean = false,
    val supportsSeason: Boolean = false,
    /** Whether selecting a season requires an exact year to also be set (e.g. Shikimori anime, MAL seasonal). */
    val requiresYearForSeason: Boolean = false,
    /** Whether selecting an exact year requires a season to also be set (e.g. MAL seasonal browse). */
    val requiresSeasonForYear: Boolean = false,
    val supportedSourceMaterials: List<MetadataSourceMaterial> = emptyList(),
    val supportsChaptersRange: Boolean = false,
    val supportsVolumesRange: Boolean = false,
    val supportsEpisodesRange: Boolean = false,
    val supportsAdultVisibility: Boolean = false,
    val supportsAdultOnlyMode: Boolean = false,
    val supportsMyListFilter: Boolean = false,
    /** Whether the provider can run a filtered browse query even when the text query is blank. */
    val supportsBlankQueryFilter: Boolean = false,
) {
    val hasAnyFilters: Boolean
        get() = supportedSorts.size > 1 ||
            supportsGenres ||
            supportsTags ||
            supportedFormats.isNotEmpty() ||
            supportedStatuses.isNotEmpty() ||
            supportedCountries.isNotEmpty() ||
            supportsYear ||
            supportsYearRange ||
            supportsSeason ||
            supportedSourceMaterials.isNotEmpty() ||
            supportsChaptersRange ||
            supportsVolumesRange ||
            supportsEpisodesRange ||
            supportsAdultVisibility ||
            supportsMyListFilter

    companion object {
        val None = MetadataFilterCapabilities()
    }
}

data class MetadataSearchFilter(
    val sort: MetadataSortOption = MetadataSortOption.DEFAULT,
    val includedGenres: Set<String> = emptySet(),
    val excludedGenres: Set<String> = emptySet(),
    val includedTags: Set<String> = emptySet(),
    val excludedTags: Set<String> = emptySet(),
    val minimumTagRank: Int = DEFAULT_MIN_TAG_RANK,
    val formats: Set<MetadataMediaFormat> = emptySet(),
    val statuses: Set<MetadataPublishingStatus> = emptySet(),
    val countryOfOrigin: MetadataCountry? = null,
    val year: Int? = null,
    val yearMin: Int? = null,
    val yearMax: Int? = null,
    val season: MetadataSeason? = null,
    val sourceMaterials: Set<MetadataSourceMaterial> = emptySet(),
    val chaptersMin: Int? = null,
    val chaptersMax: Int? = null,
    val volumesMin: Int? = null,
    val volumesMax: Int? = null,
    val episodesMin: Int? = null,
    val episodesMax: Int? = null,
    /** Adult titles are shown unless the reader hides them here or disables adult content globally. */
    val adultVisibility: MetadataAdultVisibility = MetadataAdultVisibility.INCLUDE_ALL,
    val myListFilter: MetadataMyListFilter = MetadataMyListFilter.ALL,
) {
    val activeCount: Int
        get() {
            var count = 0
            if (sort != MetadataSortOption.DEFAULT) count++
            count += includedGenres.size + excludedGenres.size
            count += includedTags.size + excludedTags.size
            if (formats.isNotEmpty()) count++
            if (statuses.isNotEmpty()) count++
            if (countryOfOrigin != null) count++
            if (year != null || yearMin != null || yearMax != null) count++
            if (season != null) count++
            if (sourceMaterials.isNotEmpty()) count++
            if (chaptersMin != null || chaptersMax != null) count++
            if (volumesMin != null || volumesMax != null) count++
            if (episodesMin != null || episodesMax != null) count++
            if (adultVisibility != MetadataAdultVisibility.INCLUDE_ALL) count++
            if (myListFilter != MetadataMyListFilter.ALL) count++
            return count
        }

    val isEmpty: Boolean
        get() = activeCount == 0

    fun coerceFor(
        capabilities: MetadataFilterCapabilities,
        contentType: ContentType? = null,
        adultTagNames: Set<String> = emptySet(),
    ): MetadataSearchFilter {
        val isVideo = contentType == ContentType.VIDEO || contentType == ContentType.HENTAI_VIDEO
        val isNovel = contentType == ContentType.NOVEL || contentType == ContentType.HENTAI_NOVEL
        val allowedFormats = capabilities.supportedFormats.filter { fmt ->
            when {
                contentType == null -> true
                isVideo -> fmt.isVideo
                isNovel -> fmt == MetadataMediaFormat.NOVEL
                else -> !fmt.isVideo && fmt != MetadataMediaFormat.NOVEL
            }
        }.toSet()
        val resolvedSort = if (sort in capabilities.supportedSorts) sort else MetadataSortOption.DEFAULT
        val resolvedAdult = when {
            !capabilities.supportsAdultVisibility -> MetadataAdultVisibility.INCLUDE_ALL
            adultVisibility == MetadataAdultVisibility.ADULT_ONLY && !capabilities.supportsAdultOnlyMode ->
                MetadataAdultVisibility.INCLUDE_ALL
            else -> adultVisibility
        }
        val hideAdult = !capabilities.supportsAdultVisibility || resolvedAdult == MetadataAdultVisibility.HIDE
        val resolvedIncludedGenres = if (capabilities.supportsGenres) {
            if (hideAdult) {
                includedGenres.filterNot { it.equals(ADULT_GENRE_NAME, ignoreCase = true) }.toSet()
            } else {
                includedGenres
            }
        } else {
            emptySet()
        }
        val resolvedExcludedGenres = if (capabilities.supportsExcludeGenres) {
            if (hideAdult) {
                excludedGenres.filterNot { it.equals(ADULT_GENRE_NAME, ignoreCase = true) }.toSet()
            } else {
                excludedGenres
            }
        } else {
            emptySet()
        }
        val resolvedIncludedTags = if (capabilities.supportsTags) {
            if (hideAdult && adultTagNames.isNotEmpty()) includedTags - adultTagNames else includedTags
        } else {
            emptySet()
        }
        val resolvedExcludedTags = if (capabilities.supportsExcludeTags) {
            if (hideAdult && adultTagNames.isNotEmpty()) excludedTags - adultTagNames else excludedTags
        } else {
            emptySet()
        }
        val hasSelectedTags = resolvedIncludedTags.isNotEmpty() || resolvedExcludedTags.isNotEmpty()
        var resolvedYear = year?.takeIf { capabilities.supportsYear }
        var resolvedSeason = season?.takeIf { capabilities.supportsSeason }
        if (capabilities.requiresYearForSeason && resolvedSeason != null && resolvedYear == null) {
            resolvedSeason = null
        }
        if (capabilities.requiresSeasonForYear && resolvedYear != null && resolvedSeason == null) {
            resolvedYear = null
        }
        val (resolvedYearMin, resolvedYearMax) = if (resolvedYear != null || !capabilities.supportsYearRange) {
            null to null
        } else {
            normalizeRange(yearMin, yearMax)
        }
        val (resolvedChaptersMin, resolvedChaptersMax) = if (capabilities.supportsChaptersRange) {
            normalizeRange(chaptersMin, chaptersMax)
        } else {
            null to null
        }
        val (resolvedVolumesMin, resolvedVolumesMax) = if (capabilities.supportsVolumesRange) {
            normalizeRange(volumesMin, volumesMax)
        } else {
            null to null
        }
        val (resolvedEpisodesMin, resolvedEpisodesMax) = if (capabilities.supportsEpisodesRange) {
            normalizeRange(episodesMin, episodesMax)
        } else {
            null to null
        }
        return copy(
            sort = resolvedSort,
            includedGenres = resolvedIncludedGenres,
            excludedGenres = resolvedExcludedGenres,
            includedTags = resolvedIncludedTags,
            excludedTags = resolvedExcludedTags,
            minimumTagRank = if (capabilities.supportsMinimumTagRank && hasSelectedTags) {
                minimumTagRank.coerceIn(0, 100)
            } else {
                DEFAULT_MIN_TAG_RANK
            },
            formats = formats.intersect(allowedFormats),
            statuses = statuses.intersect(capabilities.supportedStatuses.toSet()).let { filtered ->
                if (capabilities.supportsMultipleStatuses) filtered else filtered.firstOrNull()?.let(::setOf).orEmpty()
            },
            countryOfOrigin = countryOfOrigin?.takeIf { it in capabilities.supportedCountries },
            year = resolvedYear,
            yearMin = resolvedYearMin,
            yearMax = resolvedYearMax,
            season = resolvedSeason,
            sourceMaterials = sourceMaterials.intersect(capabilities.supportedSourceMaterials.toSet()),
            chaptersMin = resolvedChaptersMin,
            chaptersMax = resolvedChaptersMax,
            volumesMin = resolvedVolumesMin,
            volumesMax = resolvedVolumesMax,
            episodesMin = resolvedEpisodesMin,
            episodesMax = resolvedEpisodesMax,
            adultVisibility = resolvedAdult,
            myListFilter = if (capabilities.supportsMyListFilter) myListFilter else MetadataMyListFilter.ALL,
        )
    }

    companion object {
        const val ADULT_GENRE_NAME = "Hentai"
        const val DEFAULT_MIN_TAG_RANK = 18
        const val MIN_FILTER_YEAR = 1950
        const val MAX_CHAPTERS_SLIDER = 500
        const val MAX_VOLUMES_SLIDER = 100
        const val MAX_EPISODES_SLIDER = 150

        private fun normalizeRange(minValue: Int?, maxValue: Int?): Pair<Int?, Int?> {
            return if (minValue != null && maxValue != null && minValue > maxValue) {
                maxValue to minValue
            } else {
                minValue to maxValue
            }
        }
    }
}
