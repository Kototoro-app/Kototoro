
package org.skepsun.kototoro.tracking.discovery.data

import java.net.SocketTimeoutException
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import org.skepsun.kototoro.core.network.BaseHttpClient
import org.skepsun.kototoro.core.network.createKtorOkHttpClient
import org.skepsun.kototoro.tracking.discovery.PublicTrackingApi
import org.skepsun.kototoro.tracking.discovery.PublicTrackingSite
import org.skepsun.kototoro.tracking.discovery.TrackingQuery
import org.skepsun.kototoro.tracking.discovery.TrackingSectionIds
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSitePage
import org.skepsun.kototoro.tracking.discovery.domain.nextTrendingPage
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import org.skepsun.kototoro.scrobbling.anilist.data.AniListRepository
import org.skepsun.kototoro.scrobbling.bangumi.data.BangumiRepository
import org.skepsun.kototoro.scrobbling.kitsu.data.KitsuRepository
import org.skepsun.kototoro.scrobbling.mal.data.MALRepository
import org.skepsun.kototoro.scrobbling.mangaupdates.data.MangaUpdatesRepository
import org.skepsun.kototoro.scrobbling.shikimori.data.ShikimoriRepository
import org.skepsun.kototoro.scrobbling.simkl.data.SimklCatalogItem
import org.skepsun.kototoro.scrobbling.simkl.data.SimklRepository
import org.skepsun.kototoro.scrobbling.common.domain.ScrobblerRepositoryMap
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerContent
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerContentInfo
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.tracking.discovery.domain.EntityType
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.explore.domain.PureBrowseHomePolicy
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.scrobbling.mangabaka.data.MangaBakaRepository
import org.skepsun.kototoro.tracking.discovery.domain.MetadataAdultVisibility
import org.skepsun.kototoro.tracking.discovery.domain.MetadataCountry
import org.skepsun.kototoro.tracking.discovery.domain.MetadataFilterCapabilities
import org.skepsun.kototoro.tracking.discovery.domain.MetadataFilterCatalog
import org.skepsun.kototoro.tracking.discovery.domain.MetadataMediaFormat
import org.skepsun.kototoro.tracking.discovery.domain.MetadataPublishingStatus
import org.skepsun.kototoro.tracking.discovery.domain.MetadataSearchFilter
import org.skepsun.kototoro.tracking.discovery.domain.MetadataSortOption
import org.skepsun.kototoro.tracking.discovery.domain.MetadataSourceMaterial
import org.skepsun.kototoro.tracking.discovery.domain.TrackingDiscoveryScopeResolver
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteCapabilities
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteCatalog
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteCategory
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteDiscoveryService
import org.skepsun.kototoro.tracking.discovery.domain.TrackingEntitySearchResult
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteItem
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteItemDetails
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteSortOption
import org.skepsun.kototoro.tracking.discovery.domain.resolveTrackingSeason
import org.skepsun.kototoro.tracking.discovery.domain.trackingCalendarDate
import javax.inject.Inject
import javax.inject.Singleton
import java.time.LocalDate

@Singleton
class DefaultTrackingSiteDiscoveryService @Inject constructor(
    private val repositoryMap: ScrobblerRepositoryMap,
    private val aniListRepository: AniListRepository,
    private val bangumiRepository: BangumiRepository,
    private val kitsuRepository: KitsuRepository,
    private val malRepository: MALRepository,
    private val mangaUpdatesRepository: MangaUpdatesRepository,
    private val shikimoriRepository: ShikimoriRepository,
    private val simklRepository: SimklRepository,
    private val tmdbRepository: org.skepsun.kototoro.scrobbling.tmdb.data.TmdbRepository,
    private val cacheRepository: TrackingSiteCacheRepository,
    private val comickRepository: org.skepsun.kototoro.scrobbling.comick.data.ComickRepository,
    private val appSettings: AppSettings,
    @BaseHttpClient baseClient: OkHttpClient,
) : TrackingSiteDiscoveryService {

    private val publicTracking by lazy {
        PublicTrackingApi(createKtorOkHttpClient(baseClient.newBuilder().cookieJar(CookieJar.NO_COOKIES).build()))
    }

    private fun siblingCategorySortOption(
        id: String,
        nameResId: Int,
        targetCategoryId: String,
    ): TrackingSiteSortOption {
        return TrackingSiteSortOption(
            id = id,
            nameResId = nameResId,
            targetCategoryId = targetCategoryId,
        )
    }

    private fun directSortOption(
        id: String,
        nameResId: Int,
        trackingSortKey: String,
    ): TrackingSiteSortOption {
        return TrackingSiteSortOption(
            id = id,
            nameResId = nameResId,
            trackingSortKey = trackingSortKey,
        )
    }

    private fun bangumiRankCategoryOptions(): List<TrackingSiteSortOption> {
        return listOf(
            directSortOption("bangumi_rank", org.skepsun.kototoro.R.string.sort_by_ranking, "rank"),
            directSortOption("bangumi_popularity", org.skepsun.kototoro.R.string.sort_by_popularity_label, "popularity"),
            directSortOption("bangumi_collection", org.skepsun.kototoro.R.string.sort_by_collection, "collection"),
            directSortOption("bangumi_date", org.skepsun.kototoro.R.string.sort_by_date_label, "date"),
            directSortOption("bangumi_name", org.skepsun.kototoro.R.string.sort_by_name_label, "name"),
        )
    }

    private fun kitsuCategoryOptions(): List<TrackingSiteSortOption> {
        return listOf(
            directSortOption("kitsu_popularity", org.skepsun.kototoro.R.string.sort_by_popularity_label, "-userCount"),
            directSortOption("kitsu_rating", org.skepsun.kototoro.R.string.sort_by_ranking, "-averageRating"),
            directSortOption("kitsu_updated", org.skepsun.kototoro.R.string.sort_by_date_label, "-updatedAt"),
            directSortOption("kitsu_name", org.skepsun.kototoro.R.string.sort_by_name_label, "canonicalTitle"),
        )
    }

    private fun malAnimeCategoryOptions(): List<TrackingSiteSortOption> {
        return listOf(
            siblingCategorySortOption("anime_all", org.skepsun.kototoro.R.string.mal_category_anime_top, "anime_all"),
            siblingCategorySortOption("anime_airing", org.skepsun.kototoro.R.string.mal_category_anime_airing, "anime_airing"),
            siblingCategorySortOption("anime_upcoming", org.skepsun.kototoro.R.string.mal_category_anime_upcoming, "anime_upcoming"),
            siblingCategorySortOption("anime_tv", org.skepsun.kototoro.R.string.mal_category_anime_tv, "anime_tv"),
            siblingCategorySortOption("anime_movie", org.skepsun.kototoro.R.string.mal_category_anime_movie, "anime_movie"),
            siblingCategorySortOption("anime_ova", org.skepsun.kototoro.R.string.mal_category_anime_ova, "anime_ova"),
            siblingCategorySortOption("anime_special", org.skepsun.kototoro.R.string.mal_category_anime_special, "anime_special"),
            siblingCategorySortOption("anime_bypopularity", org.skepsun.kototoro.R.string.mal_category_anime_popular, "anime_bypopularity"),
            siblingCategorySortOption("anime_favorite", org.skepsun.kototoro.R.string.mal_category_anime_favorite, "anime_favorite"),
        )
    }

    private fun malMangaCategoryOptions(): List<TrackingSiteSortOption> {
        return listOf(
            siblingCategorySortOption("manga_all", org.skepsun.kototoro.R.string.mal_category_manga_top, "manga_all"),
            siblingCategorySortOption("manga_manga", org.skepsun.kototoro.R.string.mal_category_manga_manga, "manga_manga"),
            siblingCategorySortOption("manga_novels", org.skepsun.kototoro.R.string.mal_category_manga_novels, "manga_novels"),
            siblingCategorySortOption("manga_manhwa", org.skepsun.kototoro.R.string.mal_category_manga_manhwa, "manga_manhwa"),
            siblingCategorySortOption("manga_manhua", org.skepsun.kototoro.R.string.mal_category_manga_manhua, "manga_manhua"),
            siblingCategorySortOption("manga_oneshots", org.skepsun.kototoro.R.string.mal_category_manga_oneshots, "manga_oneshots"),
            siblingCategorySortOption("manga_doujin", org.skepsun.kototoro.R.string.mal_category_manga_doujin, "manga_doujin"),
            siblingCategorySortOption("manga_bypopularity", org.skepsun.kototoro.R.string.mal_category_manga_popular, "manga_bypopularity"),
            siblingCategorySortOption("manga_favorite", org.skepsun.kototoro.R.string.mal_category_manga_favorite, "manga_favorite"),
        )
    }

    private fun shikimoriAnimeCategoryOptions(): List<TrackingSiteSortOption> {
        return listOf(
            directSortOption("shiki_ranked", org.skepsun.kototoro.R.string.shiki_category_anime_ranked, "ranked"),
            directSortOption("shiki_popularity", org.skepsun.kototoro.R.string.shiki_category_anime_popular, "popularity"),
            directSortOption("shiki_aired_on", org.skepsun.kototoro.R.string.sort_by_date_label, "aired_on"),
            directSortOption("shiki_name", org.skepsun.kototoro.R.string.sort_by_name_label, "name"),
        )
    }

    private fun shikimoriMangaCategoryOptions(): List<TrackingSiteSortOption> {
        return listOf(
            directSortOption("shiki_ranked", org.skepsun.kototoro.R.string.shiki_category_manga_ranked, "ranked"),
            directSortOption("shiki_popularity", org.skepsun.kototoro.R.string.shiki_category_manga_popular, "popularity"),
            directSortOption("shiki_aired_on", org.skepsun.kototoro.R.string.sort_by_date_label, "aired_on"),
            directSortOption("shiki_name", org.skepsun.kototoro.R.string.sort_by_name_label, "name"),
        )
    }

    private fun tmdbCategories(): List<TrackingSiteCategory> {
        val labels = linkedMapOf(
            "tmdb_trending_movies" to org.skepsun.kototoro.R.string.tmdb_category_trending_movies,
            "tmdb_trending_tv" to org.skepsun.kototoro.R.string.tmdb_category_trending_tv,
            "tmdb_hidden_gem_movies" to org.skepsun.kototoro.R.string.tmdb_category_hidden_gem_movies,
            "tmdb_anime_airing" to org.skepsun.kototoro.R.string.tmdb_category_anime_airing,
            "tmdb_chinese_movies" to org.skepsun.kototoro.R.string.tmdb_category_chinese_movies,
            "tmdb_korean_movies" to org.skepsun.kototoro.R.string.tmdb_category_korean_movies,
            "tmdb_japanese_movies" to org.skepsun.kototoro.R.string.tmdb_category_japanese_movies,
            "tmdb_chinese_tv" to org.skepsun.kototoro.R.string.tmdb_category_chinese_tv,
            "tmdb_variety_tv" to org.skepsun.kototoro.R.string.tmdb_category_variety_tv,
            "tmdb_us_tv" to org.skepsun.kototoro.R.string.tmdb_category_us_tv,
            "tmdb_japanese_tv" to org.skepsun.kototoro.R.string.tmdb_category_japanese_tv,
            "tmdb_korean_tv" to org.skepsun.kototoro.R.string.tmdb_category_korean_tv,
            "tmdb_anime_tv" to org.skepsun.kototoro.R.string.tmdb_category_anime_tv,
            "tmdb_documentary_tv" to org.skepsun.kototoro.R.string.tmdb_category_documentary_tv,
            "tmdb_popular_movies" to org.skepsun.kototoro.R.string.tmdb_category_popular_movies,
            "tmdb_popular_tv" to org.skepsun.kototoro.R.string.tmdb_category_popular_tv,
            "tmdb_top_rated_movies" to org.skepsun.kototoro.R.string.tmdb_category_top_rated_movies,
            "tmdb_top_rated_tv" to org.skepsun.kototoro.R.string.tmdb_category_top_rated_tv,
            "tmdb_now_playing" to org.skepsun.kototoro.R.string.tmdb_category_now_playing,
            "tmdb_airing_today" to org.skepsun.kototoro.R.string.tmdb_category_airing_today,
        )
        val options = labels.map { (id, label) -> siblingCategorySortOption(id, label, id) }
        return labels.map { (id, label) ->
            TrackingSiteCategory(id, label, sortOptions = options, defaultSortOptionId = id)
        }
    }

    private fun simklAnimeCategoryOptions(): List<TrackingSiteSortOption> {
        return listOf(
            siblingCategorySortOption("simkl_anime_premieres", org.skepsun.kototoro.R.string.simkl_category_anime_premieres, "simkl_anime_premieres"),
            siblingCategorySortOption("simkl_anime_airing", org.skepsun.kototoro.R.string.simkl_category_anime_airing, "simkl_anime_airing"),
            siblingCategorySortOption("simkl_anime_trending", org.skepsun.kototoro.R.string.simkl_category_anime_trending, "simkl_anime_trending"),
            siblingCategorySortOption("simkl_anime_popular", org.skepsun.kototoro.R.string.simkl_category_anime_popular, "simkl_anime_popular"),
        )
    }

    private fun simklTvCategoryOptions(): List<TrackingSiteSortOption> {
        return listOf(
            siblingCategorySortOption("simkl_tv_premieres", org.skepsun.kototoro.R.string.simkl_category_tv_premieres, "simkl_tv_premieres"),
            siblingCategorySortOption("simkl_tv_airing", org.skepsun.kototoro.R.string.simkl_category_tv_airing, "simkl_tv_airing"),
        )
    }

    private fun simklMovieCategoryOptions(): List<TrackingSiteSortOption> {
        return listOf(
            siblingCategorySortOption("simkl_movies_trending", org.skepsun.kototoro.R.string.simkl_category_movies_trending, "simkl_movies_trending"),
            siblingCategorySortOption("simkl_movies_popular", org.skepsun.kototoro.R.string.simkl_category_movies_popular, "simkl_movies_popular"),
        )
    }

    private fun aniListAnimeCategoryOptions(): List<TrackingSiteSortOption> {
        return listOf(
            siblingCategorySortOption("al_anime_trending", org.skepsun.kototoro.R.string.al_category_anime_trending, "al_anime_trending"),
            siblingCategorySortOption("al_anime_recent", org.skepsun.kototoro.R.string.al_category_anime_recent, "al_anime_recent"),
            siblingCategorySortOption("al_anime_popular", org.skepsun.kototoro.R.string.al_category_anime_popular, "al_anime_popular"),
            siblingCategorySortOption("al_anime_score", org.skepsun.kototoro.R.string.al_category_anime_top, "al_anime_score"),
            siblingCategorySortOption("al_anime_upcoming", org.skepsun.kototoro.R.string.al_category_anime_upcoming, "al_anime_upcoming"),
            siblingCategorySortOption("al_anime_movies", org.skepsun.kototoro.R.string.al_category_anime_movies, "al_anime_movies"),
            siblingCategorySortOption("al_anime_series", org.skepsun.kototoro.R.string.al_category_anime_series, "al_anime_series"),
            siblingCategorySortOption("al_anime_favourites", org.skepsun.kototoro.R.string.al_category_anime_favourites, "al_anime_favourites"),
        )
    }

    private fun aniListMangaCategoryOptions(): List<TrackingSiteSortOption> {
        return listOf(
            siblingCategorySortOption("al_manga_trending", org.skepsun.kototoro.R.string.al_category_manga_trending, "al_manga_trending"),
            siblingCategorySortOption("al_manga_recent", org.skepsun.kototoro.R.string.al_category_manga_recent, "al_manga_recent"),
            siblingCategorySortOption("al_manga_popular", org.skepsun.kototoro.R.string.al_category_manga_popular, "al_manga_popular"),
            siblingCategorySortOption("al_manga_score", org.skepsun.kototoro.R.string.al_category_manga_top, "al_manga_score"),
            siblingCategorySortOption("al_manga_favourites", org.skepsun.kototoro.R.string.al_category_manga_favourites, "al_manga_favourites"),
            siblingCategorySortOption("al_manga_manhwa", org.skepsun.kototoro.R.string.al_category_manga_manhwa, "al_manga_manhwa"),
            siblingCategorySortOption("al_manga_novels", org.skepsun.kototoro.R.string.al_category_manga_novels, "al_manga_novels"),
        )
    }

    override fun getCapabilities(service: ScrobblerService): TrackingSiteCapabilities = when (service) {
        ScrobblerService.TMDB -> TrackingSiteCapabilities(
            supportsDiscovery = true,
            supportsTrending = true,
            supportsSearch = true,
            supportsDetails = true,
            supportsStatusSync = true,
            supportsManualBinding = true,
            discoveryCategories = tmdbCategories(),
        )

        ScrobblerService.COMICK -> TrackingSiteCapabilities(
            supportsDiscovery = true,
            supportsTrending = true,
            supportsSearch = true,
            supportsDetails = true,
            supportsStatusSync = true,
            supportsManualBinding = true,
            discoveryCategories = listOf(
                TrackingSiteCategory("comick_manga_popular", org.skepsun.kototoro.R.string.al_category_manga_popular),
                TrackingSiteCategory("comick_manga_weekly", org.skepsun.kototoro.R.string.comick_manga_weekly),
            ),
        )

        ScrobblerService.MANGABAKA -> if (EditionProfile.isPure) {
            TrackingSiteCapabilities(
                supportsDiscovery = true,
                supportsTrending = true,
                supportsSearch = true,
                supportsDetails = true,
                supportsStatusSync = true,
                supportsManualBinding = true,
                discoveryCategories = listOf(
                    TrackingSiteCategory("mb_manga_trending", org.skepsun.kototoro.R.string.pure_browse_category_mb_manga_trending),
                    TrackingSiteCategory("mb_manga_popular", org.skepsun.kototoro.R.string.pure_browse_category_mb_manga_popular),
                    TrackingSiteCategory("mb_manga_rating", org.skepsun.kototoro.R.string.pure_browse_category_mb_manga_rating),
                ),
            )
        } else {
            TrackingSiteCapabilities(
                supportsDiscovery = false,
                supportsTrending = false,
                supportsSearch = true,
                supportsDetails = true,
                supportsStatusSync = true,
                supportsManualBinding = true,
            )
        }
        ScrobblerService.BANGUMI -> TrackingSiteCapabilities(
            supportsDiscovery = true,
            supportsTrending = true,
            supportsSearch = true,
            supportsDetails = true,
            supportsStatusSync = true,
            supportsManualBinding = true,
            discoveryCategories = listOf(
                TrackingSiteCategory("calendar", org.skepsun.kototoro.R.string.discover_category_calendar),
                TrackingSiteCategory(
                    id = "anime",
                    nameResId = org.skepsun.kototoro.R.string.discover_category_anime_rank,
                    sortOptions = bangumiRankCategoryOptions(),
                    defaultSortOptionId = "bangumi_rank",
                ),
                TrackingSiteCategory(
                    id = "book",
                    nameResId = org.skepsun.kototoro.R.string.discover_category_book_rank,
                    sortOptions = bangumiRankCategoryOptions(),
                    defaultSortOptionId = "bangumi_rank",
                ),
                TrackingSiteCategory(
                    "music",
                    org.skepsun.kototoro.R.string.discover_category_music_rank,
                    sortOptions = bangumiRankCategoryOptions(),
                    defaultSortOptionId = "bangumi_rank",
                ),
                TrackingSiteCategory(
                    "game",
                    org.skepsun.kototoro.R.string.discover_category_game_rank,
                    sortOptions = bangumiRankCategoryOptions(),
                    defaultSortOptionId = "bangumi_rank",
                ),
                TrackingSiteCategory(
                    "real",
                    org.skepsun.kototoro.R.string.discover_category_real_rank,
                    sortOptions = bangumiRankCategoryOptions(),
                    defaultSortOptionId = "bangumi_rank",
                ),
            ),
        )

        ScrobblerService.KITSU -> TrackingSiteCapabilities(
            supportsDiscovery = true,
            supportsTrending = true,
            supportsSearch = true,
            supportsDetails = true,
            supportsStatusSync = true,
            supportsManualBinding = true,
            discoveryCategories = listOf(
                TrackingSiteCategory("calendar", org.skepsun.kototoro.R.string.discover_category_calendar),
                TrackingSiteCategory("trending_anime", org.skepsun.kototoro.R.string.kitsu_category_trending_anime, sortOptions = kitsuCategoryOptions(), defaultSortOptionId = "kitsu_popularity"),
                TrackingSiteCategory("trending_manga", org.skepsun.kototoro.R.string.kitsu_category_trending_manga, sortOptions = kitsuCategoryOptions(), defaultSortOptionId = "kitsu_popularity"),
                TrackingSiteCategory("action", org.skepsun.kototoro.R.string.kitsu_category_action, sortOptions = kitsuCategoryOptions(), defaultSortOptionId = "kitsu_popularity"),
                TrackingSiteCategory("romance", org.skepsun.kototoro.R.string.kitsu_category_romance, sortOptions = kitsuCategoryOptions(), defaultSortOptionId = "kitsu_popularity"),
                TrackingSiteCategory("fantasy", org.skepsun.kototoro.R.string.kitsu_category_fantasy, sortOptions = kitsuCategoryOptions(), defaultSortOptionId = "kitsu_popularity"),
                TrackingSiteCategory("comedy", org.skepsun.kototoro.R.string.kitsu_category_comedy, sortOptions = kitsuCategoryOptions(), defaultSortOptionId = "kitsu_popularity"),
                TrackingSiteCategory("science-fiction", org.skepsun.kototoro.R.string.kitsu_category_sci_fi, sortOptions = kitsuCategoryOptions(), defaultSortOptionId = "kitsu_popularity"),
                TrackingSiteCategory("adventure", org.skepsun.kototoro.R.string.kitsu_category_adventure, sortOptions = kitsuCategoryOptions(), defaultSortOptionId = "kitsu_popularity"),
                TrackingSiteCategory("slice-of-life", org.skepsun.kototoro.R.string.kitsu_category_slice_of_life, sortOptions = kitsuCategoryOptions(), defaultSortOptionId = "kitsu_popularity"),
                TrackingSiteCategory("drama", org.skepsun.kototoro.R.string.kitsu_category_drama, sortOptions = kitsuCategoryOptions(), defaultSortOptionId = "kitsu_popularity"),
                TrackingSiteCategory("ecchi", org.skepsun.kototoro.R.string.kitsu_category_ecchi, sortOptions = kitsuCategoryOptions(), defaultSortOptionId = "kitsu_popularity"),
                TrackingSiteCategory("supernatural", org.skepsun.kototoro.R.string.kitsu_category_supernatural, sortOptions = kitsuCategoryOptions(), defaultSortOptionId = "kitsu_popularity"),
                TrackingSiteCategory("horror", org.skepsun.kototoro.R.string.kitsu_category_horror, sortOptions = kitsuCategoryOptions(), defaultSortOptionId = "kitsu_popularity"),
                TrackingSiteCategory("isekai", org.skepsun.kototoro.R.string.kitsu_category_isekai, sortOptions = kitsuCategoryOptions(), defaultSortOptionId = "kitsu_popularity"),
            ).let { categories ->
                if (appSettings.isNsfwContentDisabled) categories.filterNot { it.id == "ecchi" } else categories
            },
        )

        ScrobblerService.MAL -> TrackingSiteCapabilities(
            supportsDiscovery = true,
            supportsTrending = true,
            supportsSearch = true,
            supportsDetails = true,
            supportsStatusSync = true,
            supportsManualBinding = true,
            discoveryCategories = listOf(
                TrackingSiteCategory(
                    id = "seasonal",
                    nameResId = org.skepsun.kototoro.R.string.mal_category_seasonal,
                    sortOptions = listOf(
                        directSortOption("mal_seasonal_popularity", org.skepsun.kototoro.R.string.sort_by_popularity_label, "anime_num_list_users"),
                        directSortOption("mal_seasonal_score", org.skepsun.kototoro.R.string.sort_by_ranking, "anime_score"),
                    ),
                    defaultSortOptionId = "mal_seasonal_popularity",
                ),
                TrackingSiteCategory("anime_all", org.skepsun.kototoro.R.string.mal_category_anime_top, sortOptions = malAnimeCategoryOptions(), defaultSortOptionId = "anime_all"),
                TrackingSiteCategory("anime_airing", org.skepsun.kototoro.R.string.mal_category_anime_airing, sortOptions = malAnimeCategoryOptions(), defaultSortOptionId = "anime_airing"),
                TrackingSiteCategory("anime_upcoming", org.skepsun.kototoro.R.string.mal_category_anime_upcoming, sortOptions = malAnimeCategoryOptions(), defaultSortOptionId = "anime_upcoming"),
                TrackingSiteCategory("anime_tv", org.skepsun.kototoro.R.string.mal_category_anime_tv, sortOptions = malAnimeCategoryOptions(), defaultSortOptionId = "anime_tv"),
                TrackingSiteCategory("anime_movie", org.skepsun.kototoro.R.string.mal_category_anime_movie, sortOptions = malAnimeCategoryOptions(), defaultSortOptionId = "anime_movie"),
                TrackingSiteCategory("anime_ova", org.skepsun.kototoro.R.string.mal_category_anime_ova, sortOptions = malAnimeCategoryOptions(), defaultSortOptionId = "anime_ova"),
                TrackingSiteCategory("anime_special", org.skepsun.kototoro.R.string.mal_category_anime_special, sortOptions = malAnimeCategoryOptions(), defaultSortOptionId = "anime_special"),
                TrackingSiteCategory("anime_bypopularity", org.skepsun.kototoro.R.string.mal_category_anime_popular, sortOptions = malAnimeCategoryOptions(), defaultSortOptionId = "anime_bypopularity"),
                TrackingSiteCategory("anime_favorite", org.skepsun.kototoro.R.string.mal_category_anime_favorite, sortOptions = malAnimeCategoryOptions(), defaultSortOptionId = "anime_favorite"),
                TrackingSiteCategory("manga_all", org.skepsun.kototoro.R.string.mal_category_manga_top, sortOptions = malMangaCategoryOptions(), defaultSortOptionId = "manga_all"),
                TrackingSiteCategory("manga_manga", org.skepsun.kototoro.R.string.mal_category_manga_manga, sortOptions = malMangaCategoryOptions(), defaultSortOptionId = "manga_manga"),
                TrackingSiteCategory("manga_novels", org.skepsun.kototoro.R.string.mal_category_manga_novels, sortOptions = malMangaCategoryOptions(), defaultSortOptionId = "manga_novels"),
                TrackingSiteCategory("manga_manhwa", org.skepsun.kototoro.R.string.mal_category_manga_manhwa, sortOptions = malMangaCategoryOptions(), defaultSortOptionId = "manga_manhwa"),
                TrackingSiteCategory("manga_manhua", org.skepsun.kototoro.R.string.mal_category_manga_manhua, sortOptions = malMangaCategoryOptions(), defaultSortOptionId = "manga_manhua"),
                TrackingSiteCategory("manga_oneshots", org.skepsun.kototoro.R.string.mal_category_manga_oneshots, sortOptions = malMangaCategoryOptions(), defaultSortOptionId = "manga_oneshots"),
                TrackingSiteCategory("manga_doujin", org.skepsun.kototoro.R.string.mal_category_manga_doujin, sortOptions = malMangaCategoryOptions(), defaultSortOptionId = "manga_doujin"),
                TrackingSiteCategory("manga_bypopularity", org.skepsun.kototoro.R.string.mal_category_manga_popular, sortOptions = malMangaCategoryOptions(), defaultSortOptionId = "manga_bypopularity"),
                TrackingSiteCategory("manga_favorite", org.skepsun.kototoro.R.string.mal_category_manga_favorite, sortOptions = malMangaCategoryOptions(), defaultSortOptionId = "manga_favorite"),
            ),
        )

        ScrobblerService.MANGAUPDATES -> TrackingSiteCapabilities(
            supportsDiscovery = true,
            supportsTrending = true,
            supportsSearch = true,
            supportsDetails = true,
            supportsStatusSync = true,
            supportsManualBinding = true,
            discoveryCategories = listOf(
                TrackingSiteCategory(
                    id = "calendar",
                    nameResId = org.skepsun.kototoro.R.string.mu_category_daily_releases,
                ),
                TrackingSiteCategory(
                    id = "mu_score",
                    nameResId = org.skepsun.kototoro.R.string.mu_category_top_rated,
                    sortOptions = listOf(
                        siblingCategorySortOption("mu_score", org.skepsun.kototoro.R.string.mu_category_top_rated, "mu_score"),
                        siblingCategorySortOption("mu_updated", org.skepsun.kototoro.R.string.mu_category_recently_updated, "mu_updated"),
                        siblingCategorySortOption("mu_year", org.skepsun.kototoro.R.string.mu_category_by_year, "mu_year"),
                        siblingCategorySortOption("mu_title", org.skepsun.kototoro.R.string.mu_category_alphabetical, "mu_title"),
                    ),
                    defaultSortOptionId = "mu_score",
                ),
                TrackingSiteCategory(
                    id = "mu_updated",
                    nameResId = org.skepsun.kototoro.R.string.mu_category_recently_updated,
                    sortOptions = listOf(
                        siblingCategorySortOption("mu_score", org.skepsun.kototoro.R.string.mu_category_top_rated, "mu_score"),
                        siblingCategorySortOption("mu_updated", org.skepsun.kototoro.R.string.mu_category_recently_updated, "mu_updated"),
                        siblingCategorySortOption("mu_year", org.skepsun.kototoro.R.string.mu_category_by_year, "mu_year"),
                        siblingCategorySortOption("mu_title", org.skepsun.kototoro.R.string.mu_category_alphabetical, "mu_title"),
                    ),
                    defaultSortOptionId = "mu_updated",
                ),
                TrackingSiteCategory(
                    id = "mu_year",
                    nameResId = org.skepsun.kototoro.R.string.mu_category_by_year,
                    sortOptions = listOf(
                        siblingCategorySortOption("mu_score", org.skepsun.kototoro.R.string.mu_category_top_rated, "mu_score"),
                        siblingCategorySortOption("mu_updated", org.skepsun.kototoro.R.string.mu_category_recently_updated, "mu_updated"),
                        siblingCategorySortOption("mu_year", org.skepsun.kototoro.R.string.mu_category_by_year, "mu_year"),
                        siblingCategorySortOption("mu_title", org.skepsun.kototoro.R.string.mu_category_alphabetical, "mu_title"),
                    ),
                    defaultSortOptionId = "mu_year",
                ),
                TrackingSiteCategory(
                    id = "mu_title",
                    nameResId = org.skepsun.kototoro.R.string.mu_category_alphabetical,
                    sortOptions = listOf(
                        siblingCategorySortOption("mu_score", org.skepsun.kototoro.R.string.mu_category_top_rated, "mu_score"),
                        siblingCategorySortOption("mu_updated", org.skepsun.kototoro.R.string.mu_category_recently_updated, "mu_updated"),
                        siblingCategorySortOption("mu_year", org.skepsun.kototoro.R.string.mu_category_by_year, "mu_year"),
                        siblingCategorySortOption("mu_title", org.skepsun.kototoro.R.string.mu_category_alphabetical, "mu_title"),
                    ),
                    defaultSortOptionId = "mu_title",
                ),
            ),
        )

        ScrobblerService.ANILIST -> TrackingSiteCapabilities(
            supportsDiscovery = true,
            supportsTrending = true,
            supportsSearch = true,
            supportsDetails = true,
            supportsStatusSync = true,
            supportsManualBinding = true,
            discoveryCategories = listOf(
                TrackingSiteCategory(
                    id = "al_anime_airing",
                    nameResId = org.skepsun.kototoro.R.string.al_category_anime_airing,
                ),
                TrackingSiteCategory(
                    id = "al_anime_trending",
                    nameResId = org.skepsun.kototoro.R.string.al_category_anime_trending,
                    sortOptions = aniListAnimeCategoryOptions(),
                    defaultSortOptionId = "al_anime_trending",
                ),
                TrackingSiteCategory(
                    id = "al_anime_recent",
                    nameResId = org.skepsun.kototoro.R.string.al_category_anime_recent,
                    sortOptions = aniListAnimeCategoryOptions(),
                    defaultSortOptionId = "al_anime_recent",
                ),
                TrackingSiteCategory(
                    id = "al_anime_popular",
                    nameResId = org.skepsun.kototoro.R.string.al_category_anime_popular,
                    sortOptions = aniListAnimeCategoryOptions(),
                    defaultSortOptionId = "al_anime_popular",
                ),
                TrackingSiteCategory(
                    id = "al_anime_score",
                    nameResId = org.skepsun.kototoro.R.string.al_category_anime_top,
                    sortOptions = aniListAnimeCategoryOptions(),
                    defaultSortOptionId = "al_anime_score",
                ),
                TrackingSiteCategory(
                    id = "al_anime_upcoming",
                    nameResId = org.skepsun.kototoro.R.string.al_category_anime_upcoming,
                    sortOptions = aniListAnimeCategoryOptions(),
                    defaultSortOptionId = "al_anime_upcoming",
                ),
                TrackingSiteCategory(
                    id = "al_anime_movies",
                    nameResId = org.skepsun.kototoro.R.string.al_category_anime_movies,
                    sortOptions = aniListAnimeCategoryOptions(),
                    defaultSortOptionId = "al_anime_movies",
                ),
                TrackingSiteCategory(
                    id = "al_anime_series",
                    nameResId = org.skepsun.kototoro.R.string.al_category_anime_series,
                    sortOptions = aniListAnimeCategoryOptions(),
                    defaultSortOptionId = "al_anime_series",
                ),
                TrackingSiteCategory(
                    id = "al_anime_favourites",
                    nameResId = org.skepsun.kototoro.R.string.al_category_anime_favourites,
                    sortOptions = aniListAnimeCategoryOptions(),
                    defaultSortOptionId = "al_anime_favourites",
                ),
                TrackingSiteCategory(
                    id = "al_manga_trending",
                    nameResId = org.skepsun.kototoro.R.string.al_category_manga_trending,
                    sortOptions = aniListMangaCategoryOptions(),
                    defaultSortOptionId = "al_manga_trending",
                ),
                TrackingSiteCategory(
                    id = "al_manga_recent",
                    nameResId = org.skepsun.kototoro.R.string.al_category_manga_recent,
                    sortOptions = aniListMangaCategoryOptions(),
                    defaultSortOptionId = "al_manga_recent",
                ),
                TrackingSiteCategory(
                    id = "al_manga_popular",
                    nameResId = org.skepsun.kototoro.R.string.al_category_manga_popular,
                    sortOptions = aniListMangaCategoryOptions(),
                    defaultSortOptionId = "al_manga_popular",
                ),
                TrackingSiteCategory(
                    id = "al_manga_score",
                    nameResId = org.skepsun.kototoro.R.string.al_category_manga_top,
                    sortOptions = aniListMangaCategoryOptions(),
                    defaultSortOptionId = "al_manga_score",
                ),
                TrackingSiteCategory(
                    id = "al_manga_favourites",
                    nameResId = org.skepsun.kototoro.R.string.al_category_manga_favourites,
                    sortOptions = aniListMangaCategoryOptions(),
                    defaultSortOptionId = "al_manga_favourites",
                ),
                TrackingSiteCategory(
                    id = "al_manga_manhwa",
                    nameResId = org.skepsun.kototoro.R.string.al_category_manga_manhwa,
                    sortOptions = aniListMangaCategoryOptions(),
                    defaultSortOptionId = "al_manga_manhwa",
                ),
                TrackingSiteCategory(
                    id = "al_manga_novels",
                    nameResId = org.skepsun.kototoro.R.string.al_category_manga_novels,
                    sortOptions = aniListMangaCategoryOptions(),
                    defaultSortOptionId = "al_manga_novels",
                ),
            ),
        )


        ScrobblerService.SHIKIMORI -> TrackingSiteCapabilities(
            supportsDiscovery = true,
            supportsTrending = true,
            supportsSearch = true,
            supportsDetails = true,
            supportsStatusSync = true,
            supportsManualBinding = true,
            discoveryCategories = listOf(
                TrackingSiteCategory(
                    id = "shiki_anime_ranked",
                    nameResId = org.skepsun.kototoro.R.string.shiki_category_anime_ranked,
                    sortOptions = shikimoriAnimeCategoryOptions(),
                    defaultSortOptionId = "shiki_ranked",
                ),
                TrackingSiteCategory(
                    id = "shiki_anime_popular",
                    nameResId = org.skepsun.kototoro.R.string.shiki_category_anime_popular,
                    sortOptions = shikimoriAnimeCategoryOptions(),
                    defaultSortOptionId = "shiki_popularity",
                ),
                TrackingSiteCategory(
                    id = "shiki_anime_ongoing",
                    nameResId = org.skepsun.kototoro.R.string.shiki_category_anime_ongoing,
                    sortOptions = shikimoriAnimeCategoryOptions(),
                    defaultSortOptionId = "shiki_ranked",
                ),
                TrackingSiteCategory(
                    id = "shiki_anime_anons",
                    nameResId = org.skepsun.kototoro.R.string.shiki_category_anime_upcoming,
                    sortOptions = shikimoriAnimeCategoryOptions(),
                    defaultSortOptionId = "shiki_popularity",
                ),
                TrackingSiteCategory(
                    "shiki_seasonal",
                    org.skepsun.kototoro.R.string.shiki_category_seasonal,
                    sortOptions = shikimoriAnimeCategoryOptions(),
                    defaultSortOptionId = "shiki_popularity",
                ),
                TrackingSiteCategory(
                    id = "shiki_manga_ranked",
                    nameResId = org.skepsun.kototoro.R.string.shiki_category_manga_ranked,
                    sortOptions = shikimoriMangaCategoryOptions(),
                    defaultSortOptionId = "shiki_ranked",
                ),
                TrackingSiteCategory(
                    id = "shiki_manga_popular",
                    nameResId = org.skepsun.kototoro.R.string.shiki_category_manga_popular,
                    sortOptions = shikimoriMangaCategoryOptions(),
                    defaultSortOptionId = "shiki_popularity",
                ),
            ),
        )

        ScrobblerService.SIMKL -> TrackingSiteCapabilities(
            supportsDiscovery = true,
            supportsTrending = true,
            supportsSearch = true,
            supportsDetails = true,
            supportsStatusSync = true,
            supportsManualBinding = true,
            discoveryCategories = listOf(
                TrackingSiteCategory("simkl_anime_premieres", org.skepsun.kototoro.R.string.simkl_category_anime_premieres, sortOptions = simklAnimeCategoryOptions(), defaultSortOptionId = "simkl_anime_premieres"),
                TrackingSiteCategory("simkl_anime_airing", org.skepsun.kototoro.R.string.simkl_category_anime_airing, sortOptions = simklAnimeCategoryOptions(), defaultSortOptionId = "simkl_anime_airing"),
                TrackingSiteCategory("simkl_anime_trending", org.skepsun.kototoro.R.string.simkl_category_anime_trending, sortOptions = simklAnimeCategoryOptions(), defaultSortOptionId = "simkl_anime_trending"),
                TrackingSiteCategory("simkl_anime_popular", org.skepsun.kototoro.R.string.simkl_category_anime_popular, sortOptions = simklAnimeCategoryOptions(), defaultSortOptionId = "simkl_anime_popular"),
                TrackingSiteCategory("simkl_tv_premieres", org.skepsun.kototoro.R.string.simkl_category_tv_premieres, sortOptions = simklTvCategoryOptions(), defaultSortOptionId = "simkl_tv_premieres"),
                TrackingSiteCategory("simkl_tv_airing", org.skepsun.kototoro.R.string.simkl_category_tv_airing, sortOptions = simklTvCategoryOptions(), defaultSortOptionId = "simkl_tv_airing"),
                TrackingSiteCategory("simkl_movies_trending", org.skepsun.kototoro.R.string.simkl_category_movies_trending, sortOptions = simklMovieCategoryOptions(), defaultSortOptionId = "simkl_movies_trending"),
                TrackingSiteCategory("simkl_movies_popular", org.skepsun.kototoro.R.string.simkl_category_movies_popular, sortOptions = simklMovieCategoryOptions(), defaultSortOptionId = "simkl_movies_popular"),
            ),
        )

    }

    override suspend fun getTrending(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
        if (catalog.isMangaUpdatesReleaseFeed) return nextTrendingPage(catalog).items
        return getTrendingPage(catalog).items
    }

    private val TrackingSiteCatalog.isMangaUpdatesReleaseFeed: Boolean
        get() = service == ScrobblerService.MANGAUPDATES && category == "mu_updated"

    override suspend fun getTrendingPage(catalog: TrackingSiteCatalog): TrackingSitePage {
        if (catalog.isMangaUpdatesReleaseFeed) return mangaUpdatesReleases(catalog)
        val items = getTrendingRaw(catalog).forEdition(catalog)
        return TrackingSitePage(items, hasMore = items.isNotEmpty(), page = catalog.page)
    }

    private fun List<TrackingSiteItem>.forEdition(catalog: TrackingSiteCatalog): List<TrackingSiteItem> =
        if (EditionProfile.isPure && catalog.contentType == ContentType.MANGA) {
            filter(PureBrowseHomePolicy::isAllowedTrackingItem)
        } else {
            this
        }

    private suspend fun getTrendingRaw(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
        if (catalog.service == ScrobblerService.KITSU) {
            return getKitsuTrending(catalog)
        }
        if (catalog.service == ScrobblerService.MANGABAKA) {
            val repo = repositoryMap[ScrobblerService.MANGABAKA] as? MangaBakaRepository ?: return emptyList()
            val sortBy = when (catalog.category) {
                "mb_manga_popular" -> "popularity_asc"
                "mb_manga_rating" -> "score_desc"
                else -> "trending_7d"
            }
            return repo.browseManga(
                sortBy = sortBy,
                page = catalog.page + 1,
                allowAdult = !appSettings.isNsfwContentDisabled,
            ).map { it.toTrackingListItem(ScrobblerService.MANGABAKA) }
        }
        if (catalog.service == ScrobblerService.COMICK) {
            if (catalog.contentType in VIDEO_CONTENT_TYPES || catalog.contentType in NOVEL_CONTENT_TYPES) return emptyList()
            return comickRepository.getRecommendations(catalog.category == "comick_manga_weekly", catalog.page)
                .map { it.toTrackingListItem(ScrobblerService.COMICK) }
        }
        if (catalog.service == ScrobblerService.MAL) {
            return getMalTrending(catalog)
        }
        if (catalog.service == ScrobblerService.MANGAUPDATES) {
            return getMangaUpdatesTrending(catalog)
        }
        if (catalog.service == ScrobblerService.ANILIST) {
            return getAniListTrending(catalog)
        }
        if (catalog.service == ScrobblerService.SHIKIMORI) {
            return getShikimoriTrending(catalog)
        }
        if (catalog.service == ScrobblerService.SIMKL) {
            return getSimklTrending(catalog)
        }
        if (catalog.service == ScrobblerService.TMDB) {
            return tmdbRepository.getDiscoveryItems(catalog.category ?: "tmdb_trending_movies", catalog.page)
                .map { it.toTrackingListItem(ScrobblerService.TMDB) }
        }
        if (catalog.service != ScrobblerService.BANGUMI) {
            return emptyList()
        }

        val requestCategory = catalog.category ?: if (EditionProfile.isPure) PureBrowseHomePolicy.BANGUMI_MANGA_HEAT else "anime"

        if (requestCategory.startsWith("bangumi_manga_")) {
            val effectiveCategory = if (requestCategory.startsWith(PureBrowseHomePolicy.BANGUMI_MANGA_TAG_PREFIX)) {
                requestCategory
            } else {
                when (catalog.trackingSortKey) {
                    "rank" -> PureBrowseHomePolicy.BANGUMI_MANGA_RANK
                    "date" -> PureBrowseHomePolicy.BANGUMI_MANGA_RECENT
                    "collection" -> PureBrowseHomePolicy.BANGUMI_MANGA_COMPLETED
                    "popularity" -> PureBrowseHomePolicy.BANGUMI_MANGA_HEAT
                    else -> requestCategory
                }
            }
            return bangumiRepository.getMangaDiscovery(
                category = effectiveCategory,
                page = catalog.page + 1,
                allowNsfw = !appSettings.isNsfwContentDisabled,
            ).map { item -> item.toTrackingListItem(ScrobblerService.BANGUMI) }
        }

        if (requestCategory.startsWith("calendar")) {
            // Calendar scrape returns all schedule items at once, so paging is ignored
            if (catalog.page > 0) return emptyList()

            val dailyCalendar = bangumiRepository.getDailyCalendar()
            val dayFilter = requestCategory.substringAfter("_", "").toIntOrNull()

            val targetDay = dayFilter ?: run {
                val cal = java.util.Calendar.getInstance()
                val today = cal.get(java.util.Calendar.DAY_OF_WEEK)
                if (today == java.util.Calendar.SUNDAY) 7 else today - 1
            }

            return dailyCalendar[targetDay].orEmpty()
                .map { item -> item.toTrackingListItem(ScrobblerService.BANGUMI) }
        }

        return bangumiRepository.getRankings(
            category = requestCategory,
            page = catalog.page + 1,
            sortOrder = catalog.trackingSortKey.toBangumiSortOrder() ?: catalog.sortOrder,
            listFilter = catalog.listFilter
        ).map { item -> item.toTrackingListItem(ScrobblerService.BANGUMI) }
    }

    override fun getFilterCapabilities(
        service: ScrobblerService,
        contentType: ContentType?,
        hasQuery: Boolean,
    ): MetadataFilterCapabilities {
        val isVideo = contentType in VIDEO_CONTENT_TYPES
        val isNovel = contentType in NOVEL_CONTENT_TYPES
        val isAll = contentType == null
        val allowAdultControls = !appSettings.isNsfwContentDisabled
        return when (service) {
            ScrobblerService.ANILIST -> {
                val formats = buildList {
                    when {
                        isAll -> {
                            add(MetadataMediaFormat.MANGA)
                            add(MetadataMediaFormat.ONE_SHOT)
                            add(MetadataMediaFormat.NOVEL)
                            add(MetadataMediaFormat.TV)
                            add(MetadataMediaFormat.TV_SHORT)
                            add(MetadataMediaFormat.MOVIE)
                            add(MetadataMediaFormat.SPECIAL)
                            add(MetadataMediaFormat.OVA)
                            add(MetadataMediaFormat.ONA)
                            add(MetadataMediaFormat.MUSIC)
                        }
                        isVideo -> {
                            add(MetadataMediaFormat.TV)
                            add(MetadataMediaFormat.TV_SHORT)
                            add(MetadataMediaFormat.MOVIE)
                            add(MetadataMediaFormat.SPECIAL)
                            add(MetadataMediaFormat.OVA)
                            add(MetadataMediaFormat.ONA)
                            add(MetadataMediaFormat.MUSIC)
                        }
                        !isNovel -> {
                            add(MetadataMediaFormat.MANGA)
                            add(MetadataMediaFormat.ONE_SHOT)
                        }
                        // AniList Novel media is fixed to NOVEL; no redundant format chips.
                    }
                }
                MetadataFilterCapabilities(
                    supportedSorts = listOf(
                        MetadataSortOption.DEFAULT,
                        MetadataSortOption.TRENDING,
                        MetadataSortOption.POPULARITY,
                        MetadataSortOption.SCORE,
                        MetadataSortOption.FAVOURITES,
                        MetadataSortOption.NEWEST,
                        MetadataSortOption.UPDATED,
                        MetadataSortOption.TITLE,
                    ),
                    supportsGenres = true,
                    supportsExcludeGenres = true,
                    supportsTags = true,
                    supportsExcludeTags = true,
                    supportsMinimumTagRank = true,
                    supportedFormats = formats,
                    supportedStatuses = listOf(
                        MetadataPublishingStatus.RELEASING,
                        MetadataPublishingStatus.FINISHED,
                        MetadataPublishingStatus.NOT_YET_RELEASED,
                        MetadataPublishingStatus.HIATUS,
                        MetadataPublishingStatus.CANCELLED,
                    ),
                    supportedCountries = listOf(
                        MetadataCountry.JP,
                        MetadataCountry.KR,
                        MetadataCountry.CN,
                        MetadataCountry.TW,
                    ),
                    supportsYear = true,
                    supportsYearRange = true,
                    supportsSeason = isVideo,
                    supportedSourceMaterials = listOf(
                        MetadataSourceMaterial.ORIGINAL,
                        MetadataSourceMaterial.MANGA,
                        MetadataSourceMaterial.LIGHT_NOVEL,
                        MetadataSourceMaterial.WEB_NOVEL,
                        MetadataSourceMaterial.NOVEL,
                        MetadataSourceMaterial.VISUAL_NOVEL,
                        MetadataSourceMaterial.VIDEO_GAME,
                        MetadataSourceMaterial.DOUJINSHI,
                        MetadataSourceMaterial.ANIME,
                        MetadataSourceMaterial.COMIC,
                        MetadataSourceMaterial.OTHER,
                    ),
                    supportsChaptersRange = !isVideo && !isAll,
                    supportsVolumesRange = !isVideo && !isAll,
                    supportsEpisodesRange = isVideo,
                    supportsAdultVisibility = allowAdultControls,
                    supportsAdultOnlyMode = allowAdultControls,
                    supportsMyListFilter = aniListRepository.isAuthorized,
                    supportsBlankQueryFilter = true,
                )
            }

            // Shikimori's /api/animes and /api/mangas endpoints natively support search + order +
            // comma-separated status + year/season when a specific media type is chosen.
            ScrobblerService.SHIKIMORI -> if (isAll) {
                MetadataFilterCapabilities.None
            } else {
                val statuses = if (isVideo) {
                    // Shikimori /api/animes only accepts ongoing, released, and anons.
                    listOf(
                        MetadataPublishingStatus.RELEASING,
                        MetadataPublishingStatus.FINISHED,
                        MetadataPublishingStatus.NOT_YET_RELEASED,
                    )
                } else {
                    listOf(
                        MetadataPublishingStatus.RELEASING,
                        MetadataPublishingStatus.FINISHED,
                        MetadataPublishingStatus.NOT_YET_RELEASED,
                        MetadataPublishingStatus.HIATUS,
                        MetadataPublishingStatus.CANCELLED,
                    )
                }
                MetadataFilterCapabilities(
                    supportedSorts = listOf(
                        MetadataSortOption.DEFAULT,
                        MetadataSortOption.SCORE,
                        MetadataSortOption.POPULARITY,
                        MetadataSortOption.NEWEST,
                        MetadataSortOption.TITLE,
                    ),
                    supportedStatuses = statuses,
                    supportsMultipleStatuses = true,
                    supportsYear = true,
                    supportsSeason = isVideo,
                    requiresYearForSeason = isVideo,
                    supportsBlankQueryFilter = true,
                )
            }

            // Kitsu's Algolia filter[text] endpoint ignores sort; rankings support sort per media type.
            // Kitsu's /api/edge/manga returns HTTP 500 for sort=canonicalTitle combined with filter[subtype],
            // so Title sort is exposed only for Video (anime) where subtype filtering is not used.
            ScrobblerService.KITSU -> if (hasQuery || isAll) {
                MetadataFilterCapabilities.None
            } else {
                MetadataFilterCapabilities(
                    supportedSorts = buildList {
                        add(MetadataSortOption.DEFAULT)
                        add(MetadataSortOption.POPULARITY)
                        add(MetadataSortOption.SCORE)
                        add(MetadataSortOption.UPDATED)
                        if (isVideo) {
                            add(MetadataSortOption.TITLE)
                        }
                    },
                    supportsBlankQueryFilter = true,
                )
            }

            // Bangumi keyword search does not wire sort; blank rankings support sort per media type.
            ScrobblerService.BANGUMI -> if (hasQuery || isAll) {
                MetadataFilterCapabilities.None
            } else {
                MetadataFilterCapabilities(
                    supportedSorts = listOf(
                        MetadataSortOption.DEFAULT,
                        MetadataSortOption.SCORE,
                        MetadataSortOption.POPULARITY,
                        MetadataSortOption.NEWEST,
                        MetadataSortOption.TITLE,
                    ),
                    supportsBlankQueryFilter = true,
                )
            }

            // MangaUpdates POST /v1/series/search supports score, year, and title orderby for both
            // keyword and blank browse (orderby=updated is rejected with HTTP 400).
            ScrobblerService.MANGAUPDATES -> if (isVideo) {
                MetadataFilterCapabilities.None
            } else {
                MetadataFilterCapabilities(
                    supportedSorts = listOf(
                        MetadataSortOption.DEFAULT,
                        MetadataSortOption.SCORE,
                        MetadataSortOption.NEWEST,
                        MetadataSortOption.TITLE,
                    ),
                    supportsBlankQueryFilter = true,
                )
            }

            // MAL v2 only exposes /v2/anime/season/{year}/{season} for blank anime browse, which
            // requires both an explicit year and an explicit season.
            ScrobblerService.MAL -> if (isVideo && !hasQuery) {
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

            ScrobblerService.TMDB,
            ScrobblerService.SIMKL,
            ScrobblerService.MANGABAKA,
            ScrobblerService.COMICK,
            -> MetadataFilterCapabilities.None
        }
    }

    override suspend fun getFilterCatalog(service: ScrobblerService): MetadataFilterCatalog {
        if (service != ScrobblerService.ANILIST) return MetadataFilterCatalog()
        cacheRepository.readFilterCatalogCache(service)?.let { return it }
        val fetched = aniListRepository.getFilterCatalog()
        if (!fetched.isEmpty) {
            cacheRepository.saveFilterCatalogCache(service, fetched)
        }
        return fetched
    }

    override suspend fun search(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
        val query = catalog.query?.trim().orEmpty()
        val filter = catalog.metadataFilter?.takeUnless { it.isEmpty }
        if (query.isEmpty() && filter == null) {
            return timedWorkSearch { getTrending(catalog) }
        }

        val contentType = catalog.contentType
        val isAll = contentType == null
        val isVideo = contentType in VIDEO_CONTENT_TYPES
        val isNovel = contentType in NOVEL_CONTENT_TYPES
        val isManga = !isAll && !isVideo && !isNovel
        val searchAnime = isAll || isVideo
        val searchReading = isAll || !isVideo

        if (catalog.service == ScrobblerService.ANILIST) {
            val perPage = if (query.isEmpty()) 20 else 10
            val offset = catalog.page * perPage
            val effectiveAdult = if (appSettings.isNsfwContentDisabled) {
                MetadataAdultVisibility.HIDE
            } else {
                filter?.adultVisibility ?: MetadataAdultVisibility.INCLUDE_ALL
            }
            return when {
                isAll && filter == null -> {
                    searchMergedDual(
                        searchAnime = true,
                        searchReading = true,
                        fetchAnime = {
                            aniListRepository.searchMedia(
                                query = query,
                                offset = offset,
                                mediaType = "ANIME",
                                perPage = perPage,
                                adultVisibility = effectiveAdult,
                            )
                        },
                        fetchReading = {
                            aniListRepository.searchMedia(
                                query = query,
                                offset = offset,
                                mediaType = "MANGA",
                                perPage = perPage,
                                adultVisibility = effectiveAdult,
                            )
                        },
                    ).map { it.toTrackingListItem(ScrobblerService.ANILIST) }
                }
                isAll && filter != null -> {
                    // Use a single combined Page.media query (type omitted) for globally sorted All
                    // searches, narrowing type only when media-specific constraints require it.
                    val hasReadingCounts = filter.chaptersMin != null ||
                        filter.chaptersMax != null ||
                        filter.volumesMin != null ||
                        filter.volumesMax != null
                    val hasVideoConstraints = filter.episodesMin != null ||
                        filter.episodesMax != null ||
                        filter.season != null
                    val narrowedMediaType = when {
                        hasReadingCounts && !hasVideoConstraints -> "MANGA"
                        hasVideoConstraints && !hasReadingCounts -> "ANIME"
                        filter.formats.isNotEmpty() && filter.formats.all { it.isVideo } -> "ANIME"
                        filter.formats.isNotEmpty() && filter.formats.none { it.isVideo } -> "MANGA"
                        else -> null
                    }
                    timedWorkSearch {
                        aniListRepository.searchMedia(
                            query = query.ifEmpty { null },
                            offset = offset,
                            mediaType = narrowedMediaType,
                            perPage = perPage,
                            filter = filter,
                            adultVisibility = effectiveAdult,
                        )
                    }.map { it.toTrackingListItem(ScrobblerService.ANILIST) }
                }
                isVideo -> {
                    timedWorkSearch {
                        aniListRepository.searchMedia(
                            query = query.ifEmpty { null },
                            offset = offset,
                            mediaType = "ANIME",
                            perPage = perPage,
                            filter = filter,
                            adultVisibility = effectiveAdult,
                        )
                    }.map { it.toTrackingListItem(ScrobblerService.ANILIST) }
                }
                isNovel -> {
                    timedWorkSearch {
                        aniListRepository.searchMedia(
                            query = query.ifEmpty { null },
                            offset = offset,
                            mediaType = "MANGA",
                            formats = ANILIST_NOVEL_FORMATS,
                            perPage = perPage,
                            filter = filter,
                            adultVisibility = effectiveAdult,
                        )
                    }.map { it.toTrackingListItem(ScrobblerService.ANILIST) }
                }
                else -> {
                    timedWorkSearch {
                        aniListRepository.searchMedia(
                            query = query.ifEmpty { null },
                            offset = offset,
                            mediaType = "MANGA",
                            formats = ANILIST_MANGA_FORMATS,
                            perPage = perPage,
                            filter = filter,
                            adultVisibility = effectiveAdult,
                        )
                    }.map { it.toTrackingListItem(ScrobblerService.ANILIST) }
                }
            }
        }
        if (filter != null) {
            if (catalog.service == ScrobblerService.SHIKIMORI && !isAll) {
                return timedWorkSearch { searchShikimoriFiltered(catalog, query.ifEmpty { null }, filter) }
            }
            if (catalog.service == ScrobblerService.MANGAUPDATES && searchReading) {
                return timedWorkSearch { searchMangaUpdatesFiltered(catalog, query.ifEmpty { null }, filter) }
            }
            if (query.isEmpty()) {
                return timedWorkSearch { filteredBrowseFallback(catalog, filter) }
            }
        }
        if (catalog.service == ScrobblerService.KITSU) {
            val offset = catalog.page * 20
            val subtypes = when {
                isNovel -> KITSU_NOVEL_SUBTYPES
                isManga -> KITSU_MANGA_SUBTYPES
                else -> null
            }
            return searchMergedDual(
                searchAnime = searchAnime,
                searchReading = searchReading,
                fetchAnime = { kitsuRepository.findAnime(query, offset) },
                fetchReading = { kitsuRepository.searchManga(query, offset, subtypes = subtypes) },
            ).map { it.toTrackingListItem(ScrobblerService.KITSU) }
        }
        if (catalog.service == ScrobblerService.MAL) {
            val offset = catalog.page * 20
            val allowNsfw = !appSettings.isNsfwContentDisabled
            return searchMergedDual(
                searchAnime = searchAnime,
                searchReading = searchReading,
                fetchAnime = { malRepository.searchAnime(query, offset, limit = 20, nsfw = allowNsfw) },
                fetchReading = { malRepository.searchManga(query, offset, limit = 20, nsfw = allowNsfw) },
            ).map { it.toTrackingListItem(ScrobblerService.MAL) }
        }
        if (catalog.service == ScrobblerService.TMDB) {
            // Movies and shows only; TMDB pages hold 20 titles.
            if (!searchAnime) return emptyList()
            return timedWorkSearch { tmdbRepository.findContent(query, catalog.page * 20) }
                .map { it.toTrackingListItem(ScrobblerService.TMDB) }
        }
        if (catalog.service == ScrobblerService.COMICK) {
            if (isNovel) return emptyList()
            val offset = catalog.page * comickRepository.pageSize
            return searchMergedDual(
                searchAnime = searchAnime, searchReading = searchReading,
                fetchAnime = { comickRepository.findContent(query, offset, isAnime = true) },
                fetchReading = { comickRepository.findContent(query, offset, isAnime = false) },
            ).map { it.toTrackingListItem(ScrobblerService.COMICK) }
        }
        if (catalog.service == ScrobblerService.MANGABAKA) {
            if (!searchReading) return emptyList()
            return timedWorkSearch { repositoryMap[catalog.service].findContent(query, catalog.page * 20) }
                .map { it.toTrackingListItem(catalog.service) }
        }
        if (catalog.service == ScrobblerService.MANGAUPDATES) {
            // MangaUpdates only supports reading content; skip entirely for VIDEO.
            // MangaUpdatesRepository.searchSeries uses page = (offset / 100) + 1 with perpage = 100.
            if (!searchReading) return emptyList()
            val offset = catalog.page * 100
            val types = when {
                isNovel -> MANGAUPDATES_NOVEL_TYPES
                isManga -> MANGAUPDATES_MANGA_TYPES
                else -> null
            }
            return timedWorkSearch { mangaUpdatesRepository.searchSeries(query, offset, types = types) }
                .map { it.toTrackingListItem(ScrobblerService.MANGAUPDATES) }
        }
        if (catalog.service == ScrobblerService.SHIKIMORI) {
            val offset = catalog.page * 10
            val censored = appSettings.isNsfwContentDisabled
            val kind = when {
                isNovel -> SHIKIMORI_NOVEL_KINDS
                isManga -> SHIKIMORI_MANGA_KINDS
                else -> null
            }
            return searchMergedDual(
                searchAnime = searchAnime,
                searchReading = searchReading,
                fetchAnime = { shikimoriRepository.findAnime(query, offset, censored = censored) },
                fetchReading = { shikimoriRepository.searchManga(query, offset, kind = kind, censored = censored) },
            ).map { it.toTrackingListItem(ScrobblerService.SHIKIMORI) }
        }
        // Bangumi and any other ScrobblerRepository: findContent() accepts isAnime to filter by media type.
        // When contentType is null, search both and interleave; otherwise search only the matching type.
        val repo = repositoryMap[catalog.service]
        val offset = catalog.page * 10
        return when {
            isAll -> {
                searchMergedDual(
                    searchAnime = true,
                    searchReading = true,
                    fetchAnime = { repo.findContent(query, offset, isAnime = true) },
                    fetchReading = { repo.findContent(query, offset, isAnime = false) },
                ).map { item -> item.toTrackingListItem(catalog.service) }
            }
            isVideo -> {
                timedWorkSearch { repo.findContent(query, offset, isAnime = true) }
                    .map { item -> item.toTrackingListItem(catalog.service) }
            }
            else -> {
                timedWorkSearch { repo.findContent(query, offset, isAnime = false) }
                    .map { item -> item.toTrackingListItem(catalog.service) }
            }
        }
    }

    private suspend fun searchMergedDual(
        searchAnime: Boolean,
        searchReading: Boolean,
        fetchAnime: suspend () -> List<ScrobblerContent>,
        fetchReading: suspend () -> List<ScrobblerContent>,
    ): List<ScrobblerContent> = coroutineScope {
        val (animeResult, readingResult) = awaitAll(
            async { searchMediaBranch(searchAnime, fetchAnime) },
            async { searchMediaBranch(searchReading, fetchReading) },
        )
        val merged = TrackingDiscoveryScopeResolver.interleaveDistinct(
            animeResult.getOrDefault(emptyList()),
            readingResult.getOrDefault(emptyList()),
        ) { it.id }
        if (merged.isEmpty()) {
            (animeResult.exceptionOrNull() ?: readingResult.exceptionOrNull())?.let { throw it }
        }
        merged
    }

    private suspend fun searchMediaBranch(
        enabled: Boolean,
        fetch: suspend () -> List<ScrobblerContent>,
    ): Result<List<ScrobblerContent>> {
        if (!enabled) return Result.success(emptyList())
        return runCatchingCancellable { timedWorkSearch(fetch) }
    }

    private suspend fun <T> timedWorkSearch(fetch: suspend () -> List<T>): List<T> =
        withTimeoutOrNull(WORK_SEARCH_TIMEOUT_MS) { fetch() } ?: throw SocketTimeoutException()

    override suspend fun searchEntities(
        service: ScrobblerService,
        entityType: EntityType,
        query: String,
        page: Int,
    ): List<TrackingEntitySearchResult> {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) {
            return emptyList()
        }
        val results = when (service) {
            ScrobblerService.ANILIST -> aniListRepository.searchEntities(entityType, trimmedQuery, page + 1)
            ScrobblerService.BANGUMI -> bangumiRepository.searchEntities(entityType, trimmedQuery, page)
            ScrobblerService.KITSU -> kitsuRepository.searchEntities(entityType, trimmedQuery, page)
            ScrobblerService.MAL -> if (page > 0) emptyList() else malRepository.searchEntities(entityType, trimmedQuery)
            ScrobblerService.MANGAUPDATES -> mangaUpdatesRepository.searchEntities(entityType, trimmedQuery, page)
            ScrobblerService.SHIKIMORI -> shikimoriRepository.searchEntities(entityType, trimmedQuery, page)
            else -> emptyList()
        }
        return results.map { item ->
            TrackingEntitySearchResult(
                service = service,
                entityType = entityType,
                remoteId = item.id,
                name = item.name,
                altName = item.altName,
                coverUrl = item.cover,
                url = item.url,
            )
        }
    }

    private companion object {
        private const val WORK_SEARCH_TIMEOUT_MS = 12_000L
        private val VIDEO_CONTENT_TYPES = setOf(ContentType.VIDEO, ContentType.HENTAI_VIDEO)
        private val NOVEL_CONTENT_TYPES = setOf(ContentType.NOVEL, ContentType.HENTAI_NOVEL)
        private val ANILIST_MANGA_FORMATS = listOf("MANGA", "ONE_SHOT")
        private val ANILIST_NOVEL_FORMATS = listOf("NOVEL")
        private const val SHIKIMORI_MANGA_KINDS = "manga,manhwa,manhua,one_shot,doujin"
        private const val SHIKIMORI_NOVEL_KINDS = "novel,light_novel"
        private const val KITSU_MANGA_SUBTYPES = "manga,manhwa,manhua,oneshot,oel,doujin"
        private const val KITSU_NOVEL_SUBTYPES = "novel"
        private val MANGAUPDATES_MANGA_TYPES = listOf("Manga", "Manhwa", "Manhua", "Doujinshi", "OEL")
        private val MANGAUPDATES_NOVEL_TYPES = listOf("Novel")
    }

    // ── Kitsu helpers ─────────────────────────

    private suspend fun getKitsuTrending(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
        val category = catalog.category ?: "trending_anime"
        val page = catalog.page + 1 // convert 0-based to 1-based
        val sort = catalog.trackingSortKey ?: "-userCount"

        return when {
            category.startsWith("calendar") -> {
                val date = trackingCalendarDate(catalog.calendarDateMillis) ?: LocalDate.now()
                kitsuRepository.getDailySchedule(date = date, page = catalog.page)
                    .map { it.toTrackingListItem(ScrobblerService.KITSU) }
            }
            category == "trending_anime" -> {
                if (catalog.trackingSortKey == null) {
                    if (catalog.page > 0) return emptyList() // trending endpoint returns all at once
                    kitsuRepository.getTrending("anime")
                        .map { it.toTrackingListItem(ScrobblerService.KITSU) }
                } else {
                    kitsuRepository.getRankings("anime", null, page, sort)
                        .map { it.toTrackingListItem(ScrobblerService.KITSU) }
                }
            }
            category == "trending_manga" -> {
                val subtypes = if (catalog.contentType == ContentType.MANGA) KITSU_MANGA_SUBTYPES else null
                if (catalog.trackingSortKey == null) {
                    if (catalog.page > 0) return emptyList()
                    kitsuRepository.getTrending("manga")
                        .map { it.toTrackingListItem(ScrobblerService.KITSU) }
                } else {
                    kitsuRepository.getRankings("manga", null, page, sort, subtypes = subtypes)
                        .map { it.toTrackingListItem(ScrobblerService.KITSU) }
                }
            }
            category == "kitsu_manga_popular" -> {
                kitsuRepository.getRankings(
                    mediaType = "manga",
                    categorySlug = null,
                    page = page,
                    sort = catalog.trackingSortKey ?: "-userCount",
                    subtypes = KITSU_MANGA_SUBTYPES,
                ).map { it.toTrackingListItem(ScrobblerService.KITSU) }
            }
            category.startsWith(PureBrowseHomePolicy.KITSU_MANGA_GENRE_PREFIX) -> {
                val slug = category.removePrefix(PureBrowseHomePolicy.KITSU_MANGA_GENRE_PREFIX).trim()
                if (slug.isEmpty()) return emptyList()
                kitsuRepository.getRankings(
                    mediaType = "manga",
                    categorySlug = slug,
                    page = page,
                    sort = catalog.trackingSortKey ?: "-userCount",
                    subtypes = KITSU_MANGA_SUBTYPES,
                ).map { it.toTrackingListItem(ScrobblerService.KITSU) }
            }
            category == "kitsu_manga_rating" -> {
                kitsuRepository.getRankings(
                    mediaType = "manga",
                    categorySlug = null,
                    page = page,
                    sort = catalog.trackingSortKey ?: "-averageRating",
                    subtypes = KITSU_MANGA_SUBTYPES,
                ).map { it.toTrackingListItem(ScrobblerService.KITSU) }
            }
            else -> {
                // Genre-based categories browse anime by default
                kitsuRepository.getRankings("anime", category, page, sort)
                    .map { it.toTrackingListItem(ScrobblerService.KITSU) }
            }
        }
    }

    // ── MAL helpers ─────────────────────────────

    private suspend fun getMalTrending(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
        val category = catalog.category ?: "anime_all"
        val limit = 20
        val offset = catalog.page * limit
        val allowNsfw = !appSettings.isNsfwContentDisabled

        // Handle seasonal anime separately
        if (category == "seasonal") {
            val date = trackingCalendarDate(catalog.calendarDateMillis) ?: LocalDate.now()
            val season = resolveTrackingSeason(date)
            return malRepository.getSeasonalAnime(
                year = season.year,
                season = season.malSeason,
                sort = catalog.trackingSortKey ?: "anime_num_list_users",
                limit = limit,
                offset = offset,
                nsfw = allowNsfw,
            )
                .map { it.toTrackingListItem(ScrobblerService.MAL) }
        }

        // Category format: "{mediaType}_{rankingType}", e.g. "anime_all", "manga_bypopularity"
        val mediaType = category.substringBefore("_")
        val rankingType = category.substringAfter("_")

        val items = when (mediaType) {
            "manga" -> malRepository.getMangaRanking(rankingType, limit, offset, nsfw = allowNsfw)
            else -> malRepository.getAnimeRanking(rankingType, limit, offset, nsfw = allowNsfw)
        }
        return items.map { it.toTrackingListItem(ScrobblerService.MAL) }
    }

    // ── MangaUpdates helpers ────────────────────

    private suspend fun mangaUpdatesReleases(catalog: TrackingSiteCatalog): TrackingSitePage {
        if (catalog.contentType in VIDEO_CONTENT_TYPES) return TrackingSitePage(emptyList(), false, catalog.page)
        val kind = if (catalog.contentType in NOVEL_CONTENT_TYPES) "NOVEL" else "MANGA"
        val page = publicTracking.sectionPage(
            PublicTrackingSite.MANGAUPDATES,
            kind,
            TrackingQuery(TrackingSectionIds.RELEASES, page = catalog.page + 1, date = LocalDate.now().toString()),
        )
        val items = page.items.mapNotNull { series ->
            if (kind == "MANGA" && MANGAUPDATES_MANGA_TYPES.none { it.equals(series.remoteType, true) }) {
                return@mapNotNull null
            }
            val altTitle = series.alternateTitles.firstOrNull { it != series.title }
            TrackingSiteItem(
                service = ScrobblerService.MANGAUPDATES,
                remoteId = series.remoteId,
                title = series.title,
                altTitle = altTitle,
                primaryTitle = series.title,
                secondaryTitle = altTitle,
                updatedAtText = series.releaseDate,
                coverUrl = series.coverUrl,
                score = series.score,
                scoreMax = series.scoreMax,
                url = series.url,
                mediaType = series.remoteType,
                startYear = series.year,
            )
        }
        return TrackingSitePage(items.forEdition(catalog), page.hasMore, catalog.page)
    }

    private suspend fun getMangaUpdatesTrending(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
        val category = catalog.category ?: "mu_score"
        val page = catalog.page + 1 // convert 0-based to 1-based
        if (category.startsWith("calendar")) {
            val date = trackingCalendarDate(catalog.calendarDateMillis) ?: LocalDate.now()
            return mangaUpdatesRepository.getDailyReleases(date = date, page = page)
                .map { it.toTrackingListItem(ScrobblerService.MANGAUPDATES) }
        }

        if (category.startsWith(PureBrowseHomePolicy.MANGAUPDATES_MANGA_GENRE_PREFIX)) {
            val genre = category.removePrefix(PureBrowseHomePolicy.MANGAUPDATES_MANGA_GENRE_PREFIX).trim()
            if (genre.isEmpty()) return emptyList()
            return mangaUpdatesRepository.getRankings(
                orderby = catalog.trackingSortKey ?: "score",
                page = page,
                genre = genre,
                types = MANGAUPDATES_MANGA_TYPES,
            ).map { it.toTrackingListItem(ScrobblerService.MANGAUPDATES) }
        }

        val orderby = catalog.trackingSortKey ?: when {
            category == PureBrowseHomePolicy.MU_MANGA_WEEKLY -> "week_pos"
            category.contains("score") -> "score"
            category.contains("year") -> "year"
            category.contains("title") -> "title"
            else -> "score"
        }

        return mangaUpdatesRepository.getRankings(
            orderby = orderby,
            page = page,
            types = if (catalog.contentType == ContentType.MANGA) MANGAUPDATES_MANGA_TYPES else null,
        )
            .map { it.toTrackingListItem(ScrobblerService.MANGAUPDATES) }
    }

    // ── AniList helpers ────────────────────

    private suspend fun getAniListTrending(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
        val category = catalog.category ?: "al_anime_trending"
        val page = catalog.page + 1
        val allowAdult = !appSettings.isNsfwContentDisabled
        if (category == "al_anime_airing") {
            val dateMillis = catalog.calendarDateMillis ?: System.currentTimeMillis()
            return aniListRepository.getAiringSchedule(
                dateMillis = dateMillis,
                page = page,
                allowAdult = allowAdult,
            ).map { it.toTrackingListItem(ScrobblerService.ANILIST) }
        }

        if (category.startsWith(PureBrowseHomePolicy.ANILIST_MANGA_GENRE_PREFIX)) {
            val genre = category.removePrefix(PureBrowseHomePolicy.ANILIST_MANGA_GENRE_PREFIX).trim()
            if (genre.isEmpty()) return emptyList()
            return aniListRepository.getTrending(
                mediaType = "MANGA",
                sort = catalog.trackingSortKey ?: "POPULARITY_DESC",
                page = page,
                allowAdult = allowAdult,
                formats = ANILIST_MANGA_FORMATS,
                genre = genre,
            ).map { it.toTrackingListItem(ScrobblerService.ANILIST) }
        }

        val mediaType = if (category.contains("manga")) "MANGA" else "ANIME"
        val recentlyReleased = isAniListRecentlyReleasedCategory(category)
        val sort = catalog.trackingSortKey ?: when {
            recentlyReleased -> "START_DATE_DESC"
            category.contains("trending") -> "TRENDING_DESC"
            category.contains("popular") -> "POPULARITY_DESC"
            category.contains("score") -> "SCORE_DESC"
            category.contains("upcoming") -> "START_DATE_DESC"
            category.contains("favourites") -> "FAVOURITES_DESC"
            category == "al_anime_movies" -> "POPULARITY_DESC"
            category == "al_anime_series" -> "SCORE_DESC"
            category == "al_manga_manhwa" -> "POPULARITY_DESC"
            category == "al_manga_novels" -> "POPULARITY_DESC"
            else -> "TRENDING_DESC"
        }
        val format = when (category) {
            "al_anime_movies" -> "MOVIE"
            "al_anime_series", "al_anime_favourites" -> "TV"
            "al_manga_novels" -> "NOVEL"
            else -> null
        }
        val countryOfOrigin = when (category) {
            "al_manga_manhwa" -> "KR"
            "al_manga_novels" -> "JP"
            else -> null
        }

        val formats = if (catalog.contentType == ContentType.MANGA && mediaType == "MANGA" && category != "al_manga_novels") {
            ANILIST_MANGA_FORMATS
        } else {
            null
        }

        return aniListRepository.getTrending(
            mediaType = mediaType,
            sort = sort,
            page = page,
            format = format,
            countryOfOrigin = countryOfOrigin,
            allowAdult = allowAdult,
            releasedBeforeTomorrow = recentlyReleased,
            formats = formats,
        )
            .map { it.toTrackingListItem(ScrobblerService.ANILIST) }
    }

    override suspend fun getTitleLogoUrl(service: ScrobblerService, remoteId: Long, language: String): String? =
        if (service == ScrobblerService.TMDB) tmdbRepository.getLogoUrl(remoteId, language) else null

    override suspend fun getDetails(service: ScrobblerService, remoteId: Long, urlHint: String?): TrackingSiteItemDetails {
        if (service == ScrobblerService.MAL) {
            return getMalDetails(remoteId, urlHint)
        }
        if (service == ScrobblerService.KITSU) {
            return getKitsuDetails(remoteId, urlHint)
        }
        if (service == ScrobblerService.SHIKIMORI) {
            return getShikimoriDetails(remoteId, urlHint)
        }
        if (service == ScrobblerService.COMICK) {
            return runCatchingCancellable {
                val info = comickRepository.getContentInfo(remoteId)
                info.toTrackingDetails(service = service, contentType = info.contentType)
            }.getOrElse { failure ->
                cacheRepository.readDetails(service, remoteId) ?: throw failure
            }
        }
        val info = repositoryMap[service].getContentInfo(remoteId)
        val cachedUrl = urlHint ?: runCatching { cacheRepository.readDetails(service, remoteId)?.url }.getOrNull()
        val resolvedUrl = info.url ?: cachedUrl

        val contentType = when {
            service == ScrobblerService.MANGAUPDATES -> org.skepsun.kototoro.parsers.model.ContentType.MANGA
            service == ScrobblerService.ANILIST && resolvedUrl?.contains("/anime/") == true -> org.skepsun.kototoro.parsers.model.ContentType.VIDEO
            service == ScrobblerService.ANILIST && resolvedUrl?.contains("/manga/") == true -> org.skepsun.kototoro.parsers.model.ContentType.MANGA
            else -> null
        }

        return info.toTrackingDetails(
            service = service,
            contentType = contentType,
        )
    }

    override suspend fun getEntityDetails(
        service: ScrobblerService,
        entityType: EntityType,
        remoteId: Long,
        urlHint: String?,
    ): TrackingSiteItemDetails? {
        cacheRepository.readEntityDetails(service, entityType, remoteId)?.let { cached ->
            if (cached.hasEntityRichMetadata()) {
                return cached
            }
        }
        val resolved = when (service) {
            ScrobblerService.ANILIST -> aniListRepository.getEntityInfo(entityType, remoteId)
            ScrobblerService.BANGUMI -> bangumiRepository.getEntityInfo(entityType, remoteId)
            ScrobblerService.KITSU -> kitsuRepository.getEntityInfo(entityType, remoteId)
            ScrobblerService.MAL -> malRepository.getEntityInfo(entityType, remoteId)
            ScrobblerService.MANGAUPDATES -> mangaUpdatesRepository.getEntityInfo(entityType, remoteId, urlHint)
            ScrobblerService.SHIKIMORI -> shikimoriRepository.getEntityInfo(entityType, remoteId)
            else -> null
        }?.toTrackingDetails(service = service, contentType = null)
            ?.let { details ->
                details.copy(url = urlHint ?: details.url)
            }
        if (resolved != null) {
            cacheRepository.saveEntityDetails(service, entityType, resolved)
        }
        return resolved
    }

    private suspend fun getMalDetails(remoteId: Long, urlHint: String?): TrackingSiteItemDetails {
        // Use URL hint from the intent, or fall back to cached URL
        val url = urlHint ?: runCatching {
            cacheRepository.readDetails(ScrobblerService.MAL, remoteId)?.url
        }.getOrNull()

        val isAnime = url?.contains("/anime/") == true

        val info = if (isAnime) {
            malRepository.getAnimeInfo(remoteId)
        } else {
            malRepository.getContentInfo(remoteId)
        }
        return info.toTrackingDetails(
            service = ScrobblerService.MAL,
            contentType = if (isAnime) org.skepsun.kototoro.parsers.model.ContentType.VIDEO else org.skepsun.kototoro.parsers.model.ContentType.MANGA,
        )
    }

    private suspend fun getKitsuDetails(remoteId: Long, urlHint: String?): TrackingSiteItemDetails {
        val url = urlHint ?: runCatching {
            cacheRepository.readDetails(ScrobblerService.KITSU, remoteId)?.url
        }.getOrNull()

        val isAnime = url?.contains("/anime/") == true

        val info = if (isAnime) {
            kitsuRepository.getAnimeInfo(remoteId)
        } else {
            kitsuRepository.getContentInfo(remoteId)
        }
        return info.toTrackingDetails(
            service = ScrobblerService.KITSU,
            contentType = if (isAnime) org.skepsun.kototoro.parsers.model.ContentType.VIDEO else org.skepsun.kototoro.parsers.model.ContentType.MANGA,
        )
    }

    // ── Shikimori helpers ────────────────────

    private suspend fun getShikimoriTrending(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
        val category = catalog.category ?: "shiki_anime_ranked"
        val page = catalog.page + 1
        val limit = 20
        val order = catalog.trackingSortKey
        val censored = appSettings.isNsfwContentDisabled

        if (category == "shiki_seasonal") {
            val date = trackingCalendarDate(catalog.calendarDateMillis) ?: LocalDate.now()
            val season = resolveTrackingSeason(date)
            return shikimoriRepository.getAnimeList(
                order = order ?: "popularity",
                season = season.shikimoriSeason,
                page = page,
                limit = limit,
                censored = censored,
            ).map { it.toTrackingListItem(ScrobblerService.SHIKIMORI) }
        }

        if (category.startsWith(PureBrowseHomePolicy.SHIKIMORI_MANGA_GENRE_PREFIX)) {
            val genreId = category.removePrefix(PureBrowseHomePolicy.SHIKIMORI_MANGA_GENRE_PREFIX).trim()
            if (genreId.isEmpty()) return emptyList()
            return shikimoriRepository.getMangaList(
                order = order ?: "popularity",
                kind = SHIKIMORI_MANGA_KINDS,
                genre = genreId,
                page = page,
                limit = limit,
                censored = censored,
            ).map { it.toTrackingListItem(ScrobblerService.SHIKIMORI) }
        }

        return when (category) {
            "shiki_anime_ranked" -> shikimoriRepository.getAnimeList(order = order ?: "ranked", page = page, limit = limit, censored = censored)
            "shiki_anime_popular" -> shikimoriRepository.getAnimeList(order = order ?: "popularity", page = page, limit = limit, censored = censored)
            "shiki_anime_ongoing" -> shikimoriRepository.getAnimeList(order = order ?: "ranked", status = "ongoing", page = page, limit = limit, censored = censored)
            "shiki_anime_anons" -> shikimoriRepository.getAnimeList(order = order ?: "popularity", status = "anons", page = page, limit = limit, censored = censored)
            PureBrowseHomePolicy.SHIKIMORI_MANGA_TRENDING -> shikimoriRepository.getMangaList(
                order = order ?: "popularity",
                status = "ongoing",
                kind = if (catalog.contentType == ContentType.MANGA) SHIKIMORI_MANGA_KINDS else null,
                page = page,
                limit = limit,
                censored = censored,
            )
            "shiki_manga_ranked" -> shikimoriRepository.getMangaList(
                order = order ?: "ranked",
                kind = if (catalog.contentType == ContentType.MANGA) SHIKIMORI_MANGA_KINDS else null,
                page = page,
                limit = limit,
                censored = censored,
            )
            "shiki_manga_popular" -> shikimoriRepository.getMangaList(
                order = order ?: "popularity",
                kind = if (catalog.contentType == ContentType.MANGA) SHIKIMORI_MANGA_KINDS else null,
                page = page,
                limit = limit,
                censored = censored,
            )
            else -> emptyList()
        }.map { it.toTrackingListItem(ScrobblerService.SHIKIMORI) }
    }

    private suspend fun getShikimoriDetails(remoteId: Long, urlHint: String?): TrackingSiteItemDetails {
        val url = urlHint ?: runCatching {
            cacheRepository.readDetails(ScrobblerService.SHIKIMORI, remoteId)?.url
        }.getOrNull()

        val isAnime = url?.contains("/animes/") == true

        val info = if (isAnime) {
            shikimoriRepository.getAnimeInfo(remoteId)
        } else {
            shikimoriRepository.getContentInfo(remoteId)
        }
        return info.toTrackingDetails(
            service = ScrobblerService.SHIKIMORI,
            contentType = if (isAnime) org.skepsun.kototoro.parsers.model.ContentType.VIDEO else org.skepsun.kototoro.parsers.model.ContentType.MANGA,
        )
    }

    private suspend fun getSimklTrending(catalog: TrackingSiteCatalog): List<TrackingSiteItem> {
        val category = catalog.category ?: "simkl_anime_trending"
        return simklRepository.getDiscoveryItems(
            categoryId = category,
            page = catalog.page,
            calendarDateMillis = catalog.calendarDateMillis,
        )
            .map { it.toTrackingListItem(ScrobblerService.SIMKL) }
    }

    private fun String?.toBangumiSortOrder(): org.skepsun.kototoro.parsers.model.SortOrder? {
        return when (this) {
            "rank" -> org.skepsun.kototoro.parsers.model.SortOrder.RATING
            "popularity" -> org.skepsun.kototoro.parsers.model.SortOrder.POPULARITY
            "collection" -> org.skepsun.kototoro.parsers.model.SortOrder.ADDED
            "date" -> org.skepsun.kototoro.parsers.model.SortOrder.NEWEST
            "name" -> org.skepsun.kototoro.parsers.model.SortOrder.ALPHABETICAL
            else -> null
        }
    }

    private suspend fun searchShikimoriFiltered(
        catalog: TrackingSiteCatalog,
        query: String?,
        filter: MetadataSearchFilter,
    ): List<TrackingSiteItem> {
        val isVideo = catalog.contentType in VIDEO_CONTENT_TYPES
        val isNovel = catalog.contentType in NOVEL_CONTENT_TYPES
        val censored = appSettings.isNsfwContentDisabled
        val order = when (filter.sort) {
            MetadataSortOption.SCORE -> "ranked"
            MetadataSortOption.POPULARITY -> "popularity"
            MetadataSortOption.NEWEST -> "aired_on"
            MetadataSortOption.TITLE -> "name"
            else -> if (!query.isNullOrBlank()) null else "ranked"
        }
        val status = filter.statuses.mapNotNull { st ->
            when (st) {
                MetadataPublishingStatus.RELEASING -> "ongoing"
                MetadataPublishingStatus.FINISHED -> "released"
                MetadataPublishingStatus.NOT_YET_RELEASED -> "anons"
                MetadataPublishingStatus.HIATUS -> if (isVideo) null else "paused"
                MetadataPublishingStatus.CANCELLED -> if (isVideo) null else "discontinued"
            }
        }.takeIf { it.isNotEmpty() }?.joinToString(",")
        val season = when {
            isVideo && filter.season != null ->
                "${filter.season.name.lowercase()}_${filter.year ?: LocalDate.now().year}"
            filter.year != null -> filter.year.toString()
            else -> null
        }
        val page = catalog.page + 1
        return if (isVideo) {
            shikimoriRepository.getAnimeList(
                order = order,
                status = status,
                season = season,
                search = query,
                page = page,
                limit = 20,
                censored = censored,
            )
        } else {
            val kind = if (isNovel) SHIKIMORI_NOVEL_KINDS else SHIKIMORI_MANGA_KINDS
            shikimoriRepository.getMangaList(
                order = order,
                status = status,
                season = season,
                kind = kind,
                search = query,
                page = page,
                limit = 20,
                censored = censored,
            )
        }.map { it.toTrackingListItem(ScrobblerService.SHIKIMORI) }
    }

    private suspend fun searchMangaUpdatesFiltered(
        catalog: TrackingSiteCatalog,
        query: String?,
        filter: MetadataSearchFilter,
    ): List<TrackingSiteItem> {
        val isNovel = catalog.contentType in NOVEL_CONTENT_TYPES
        val isManga = catalog.contentType != null && !isNovel && catalog.contentType !in VIDEO_CONTENT_TYPES
        val orderby = when (filter.sort) {
            MetadataSortOption.NEWEST -> "year"
            MetadataSortOption.TITLE -> "title"
            else -> "score"
        }
        val types = when {
            isNovel -> MANGAUPDATES_NOVEL_TYPES
            isManga -> MANGAUPDATES_MANGA_TYPES
            else -> null
        }
        return mangaUpdatesRepository.getRankings(
            orderby = orderby,
            page = catalog.page + 1,
            search = query,
            types = types,
        ).map { it.toTrackingListItem(ScrobblerService.MANGAUPDATES) }
    }

    private suspend fun filteredBrowseFallback(
        catalog: TrackingSiteCatalog,
        filter: MetadataSearchFilter,
    ): List<TrackingSiteItem> {
        val isVideo = catalog.contentType in VIDEO_CONTENT_TYPES
        val isNovel = catalog.contentType in NOVEL_CONTENT_TYPES
        val isManga = catalog.contentType != null && !isVideo && !isNovel
        return when (catalog.service) {
            ScrobblerService.KITSU -> {
                val sortKey = when (filter.sort) {
                    MetadataSortOption.SCORE -> "-averageRating"
                    MetadataSortOption.UPDATED -> "-updatedAt"
                    MetadataSortOption.TITLE -> if (isVideo) "canonicalTitle" else "-userCount"
                    else -> "-userCount"
                }
                val media = if (isVideo) "anime" else "manga"
                val subtypes = when {
                    isNovel -> KITSU_NOVEL_SUBTYPES
                    isManga -> KITSU_MANGA_SUBTYPES
                    else -> null
                }
                kitsuRepository.getRankings(media, null, catalog.page + 1, sortKey, subtypes = subtypes)
                    .map { it.toTrackingListItem(ScrobblerService.KITSU) }
            }

            ScrobblerService.BANGUMI -> {
                val sortKey = when (filter.sort) {
                    MetadataSortOption.POPULARITY -> "popularity"
                    MetadataSortOption.NEWEST -> "date"
                    MetadataSortOption.TITLE -> "name"
                    else -> "rank"
                }
                val category = if (isVideo) "anime" else "book"
                getTrending(catalog.copy(category = category, trackingSortKey = sortKey))
            }

            ScrobblerService.MAL -> {
                val year = filter.year
                val season = filter.season
                if (isVideo && year != null && season != null) {
                    malRepository.getSeasonalAnime(
                        year = year,
                        season = season.name.lowercase(),
                        sort = "anime_num_list_users",
                        limit = 20,
                        offset = catalog.page * 20,
                        nsfw = !appSettings.isNsfwContentDisabled,
                    ).map { it.toTrackingListItem(ScrobblerService.MAL) }
                } else {
                    getTrending(catalog)
                }
            }

            else -> getTrending(catalog)
        }
    }

    private fun ScrobblerContent.toTrackingListItem(service: ScrobblerService): TrackingSiteItem {
        val fallbackTitlePair = when (service) {
            ScrobblerService.BANGUMI -> (altName ?: name) to name.takeIf { altName != null && altName != name }
            ScrobblerService.ANILIST,
            ScrobblerService.SHIKIMORI,
            -> (altName ?: name) to name.takeIf { altName != null && altName != name }
            else -> name to altName
        }
        return TrackingSiteItem(
            service = service,
            remoteId = id,
            title = name,
            titleVariants = titleVariants,
            altTitle = altName,
            primaryTitle = primaryTitle ?: fallbackTitlePair.first,
            secondaryTitle = secondaryTitle ?: fallbackTitlePair.second,
            progressText = progressText,
            updatedAtText = updatedAtText,
            coverUrl = cover,
            subtitle = subtitle,
            score = score,
            scoreMax = scoreMax,
            url = url,
            totalEpisodes = totalEpisodes,
            mediaType = mediaType,
            status = status,
            startYear = startYear,
        )
    }

    private fun SimklCatalogItem.toTrackingListItem(service: ScrobblerService): TrackingSiteItem {
        return TrackingSiteItem(
            service = service,
            remoteId = remoteId,
            title = title,
            titleVariants = titleVariants,
            altTitle = altTitle,
            primaryTitle = title,
            secondaryTitle = altTitle,
            coverUrl = coverUrl,
            subtitle = subtitle,
            score = score,
            scoreMax = 10f,
            url = url,
        )
    }

    private fun ScrobblerContentInfo.toTrackingDetails(service: ScrobblerService, contentType: org.skepsun.kototoro.parsers.model.ContentType? = null): TrackingSiteItemDetails {
        return TrackingSiteItemDetails(
            service = service,
            remoteId = id,
            title = name,
            titleVariants = titleVariants,
            coverUrl = cover,
            contentType = contentType ?: this.contentType,
            description = descriptionHtml,
            score = score,
            rank = rank,
            tags = tags,
            authors = authors,
            staff = staff.map { person ->
                TrackingSiteItemDetails.PersonInfo(
                    id = person.id,
                    name = person.name,
                    avatarUrl = person.avatarUrl,
                    url = person.url,
                    role = person.role,
                )
            },
            totalEpisodes = totalEpisodes,
            url = url,
            infoboxProperties = infoboxProperties,
            episodes = episodes.map { ep ->
                TrackingSiteItemDetails.EpisodeInfo(
                    number = ep.number,
                    title = ep.title,
                    url = ep.url,
                )
            },
            characters = characters.map { character ->
                TrackingSiteItemDetails.CharacterInfo(
                    id = character.id,
                    name = character.name,
                    coverUrl = character.coverUrl,
                    role = character.role,
                    url = character.url,
                    voiceActors = character.voiceActors.map { actor ->
                        TrackingSiteItemDetails.PersonInfo(
                            id = actor.id,
                            name = actor.name,
                            avatarUrl = actor.avatarUrl,
                            url = actor.url,
                            role = actor.role,
                        )
                    },
                )
            },
            commentThreads = commentThreads.map { thread ->
                TrackingSiteItemDetails.CommentThread(
                    id = thread.id,
                    userName = thread.userName,
                    userUrl = thread.userUrl,
                    avatarUrl = thread.avatarUrl,
                    rating = thread.rating,
                    status = thread.status,
                    postedAt = thread.postedAt,
                    content = thread.content,
                    replies = thread.replies.map { reply ->
                        TrackingSiteItemDetails.CommentReply(
                            id = reply.id,
                            userName = reply.userName,
                            userUrl = reply.userUrl,
                            avatarUrl = reply.avatarUrl,
                            postedAt = reply.postedAt,
                            content = reply.content,
                        )
                    },
                )
            },
            reviews = reviews.map { review ->
                TrackingSiteItemDetails.ReviewEntry(
                    id = review.id,
                    title = review.title,
                    authorName = review.authorName,
                    authorUrl = review.authorUrl,
                    avatarUrl = review.avatarUrl,
                    postedAt = review.postedAt,
                    excerpt = review.excerpt,
                    url = review.url,
                    repliesCount = review.repliesCount,
                )
            },
            relatedWorks = relatedWorks.map { rw ->
                TrackingSiteItemDetails.RelatedWork(
                    id = rw.id,
                    titleVariants = rw.titleVariants,
                    title = rw.title,
                    coverUrl = rw.coverUrl,
                    relationship = rw.relationship,
                    url = rw.url,
                )
            },
            recommendations = recommendations.map { rec ->
                TrackingSiteItemDetails.RelatedWork(
                    id = rec.id,
                    titleVariants = rec.titleVariants,
                    title = rec.title,
                    coverUrl = rec.coverUrl,
                    url = rec.url,
                )
            },
            extraSections = extraSections.map { section ->
                TrackingSiteItemDetails.RelatedSection(
                    title = section.title,
                    items = section.items.map { item ->
                        TrackingSiteItemDetails.RelatedWork(
                            id = item.id,
                            titleVariants = item.titleVariants,
                            title = item.title,
                            coverUrl = item.coverUrl,
                            relationship = item.relationship,
                            url = item.url,
                        )
                    },
                )
            },
            actions = actions.map { action ->
                TrackingSiteItemDetails.ExternalAction(
                    title = action.title,
                    url = action.url,
                )
            },
        )
    }

    private fun TrackingSiteItemDetails.hasEntityRichMetadata(): Boolean {
        return coverUrl != null ||
            description != null ||
            infoboxProperties.isNotEmpty() ||
            relatedWorks.isNotEmpty() ||
            extraSections.isNotEmpty() ||
            actions.isNotEmpty()
    }
}
