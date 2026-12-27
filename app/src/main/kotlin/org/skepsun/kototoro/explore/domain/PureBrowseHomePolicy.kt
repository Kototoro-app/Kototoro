package org.skepsun.kototoro.explore.domain

import org.skepsun.kototoro.core.model.ContentTypeFamily
import org.skepsun.kototoro.core.model.GlobalTagBlacklist
import org.skepsun.kototoro.core.model.TestContentSource
import org.skepsun.kototoro.core.model.UnknownContentSource
import org.skepsun.kototoro.core.model.contentFamily
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.model.unwrap
import org.skepsun.kototoro.core.parser.external.ExternalContentSource
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.tracking.discovery.domain.TrackingDiscoveryScopeResolver
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteItem
import org.skepsun.kototoro.tracking.discovery.domain.resolveCardContentType
import org.skepsun.kototoro.tracking.domain.TrackingDiscoveryCatalog
import org.skepsun.kototoro.tracking.domain.TrackingSectionParameter
import java.util.Locale

enum class PureBrowseHomeMode {
    LOCAL,
    TRACKING,
}

/**
 * Varied iOS-aligned shelf visual styles for Kototoro Pure's Browse rails
 * (mirroring iOS `BrowseHomeView.HomeRailStyle` + `HomeShelves` + ranked charts).
 */
enum class PureBrowseRailStyle {
    /** Asymmetric Spotlight Mosaic: 1 large tall hero cover (~168x252dp) beside a 2x2 stack of compact tiles (~80x122dp). */
    FEATURED_MIX,
    /** Large Landscape Showcase Cards (~296x168dp wide 16:9 atmospheric cards with HCT gradient, bold title & pills). */
    EDITORIAL_WIDE,
    /** Horizontal-paged 3-row Leaderboard Columns (~286dp wide, 52x72dp thumb + bold Monet #1..#9 rank + title + score). */
    RANKED_CHART,
    /** Classic Tall Book-Spine Posters (~138x208dp vertical 2:3 cards with editorial spine framing & clean bottom title). */
    IMMERSIVE_POSTER,
    /** High-Density Mini Cover Wall (4-col x 2-row compact ~80x116dp mini covers on phone, 6-col on wide screens). */
    COMPACT_COVER_WALL,
}

data class PureTrackingCategoryEntry(
    val service: ScrobblerService,
    val categoryId: String,
    val value: String,
    val title: String,
)

/**
 * Pure Browse home alignment rules matching iOS `BrowseHomeView` / `LocalHomeView`:
 * - Multi-tracker list contains ONLY manga-capable sites (`service.publicSite.supports("MANGA")`),
 *   strictly excluding video-only sites (TMDB, SIMKL).
 * - Smart default mode (`browse.local.choice`): defaults to tracking site before there is reading
 *   history, and switches to `本地推荐` once reading history exists; explicit user choices always win.
 * - Strict manga-only filtering for tracking categories, tracking items, and local shelves.
 */
object PureBrowseHomePolicy {

    const val CHOICE_AUTO = ""
    const val CHOICE_LOCAL = "local"
    const val CHOICE_SITE = "site"

    const val HERO_CAROUSEL_LIMIT = 20

    const val BANGUMI_MANGA_HEAT = "bangumi_manga_heat"
    const val BANGUMI_MANGA_RECENT = "bangumi_manga_recent"
    const val BANGUMI_MANGA_COMPLETED = "bangumi_manga_completed"
    const val BANGUMI_MANGA_RANK = "bangumi_manga_rank"
    const val SHIKIMORI_MANGA_TRENDING = "shiki_manga_trending"
    const val MU_MANGA_WEEKLY = "mu_weekly"

    const val BANGUMI_MANGA_TAG_PREFIX = "bangumi_manga_tag:"
    const val ANILIST_MANGA_GENRE_PREFIX = "al_manga_genre:"
    const val KITSU_MANGA_GENRE_PREFIX = "kitsu_manga_genre:"
    const val SHIKIMORI_MANGA_GENRE_PREFIX = "shiki_manga_genre:"
    const val MANGAUPDATES_MANGA_GENRE_PREFIX = "mu_manga_genre:"

    val bangumiPureMangaCategories: List<String> = listOf(
        BANGUMI_MANGA_RECENT,
        BANGUMI_MANGA_HEAT,
        BANGUMI_MANGA_COMPLETED,
        BANGUMI_MANGA_RANK,
    )

    private val PREFERRED_TRACKER_ORDER = listOf(
        ScrobblerService.BANGUMI,
        ScrobblerService.ANILIST,
        ScrobblerService.MAL,
        ScrobblerService.KITSU,
        ScrobblerService.SHIKIMORI,
        ScrobblerService.MANGAUPDATES,
        ScrobblerService.MANGABAKA,
        ScrobblerService.COMICK,
    )

    private val NON_MANGA_MEDIA_TOKENS = listOf(
        "LIGHT NOVEL",
        "LIGHT_NOVEL",
        "WEB NOVEL",
        "WEB_NOVEL",
        "NOVEL",
        "RANOBE",
        "小说",
        "轻小说",
        "画集",
        "ANIME",
        "MOVIE",
        "FILM",
        "OVA",
        "ONA",
        "TV",
        "MUSIC",
        "GAME",
        "REAL",
        "DRAMA",
        "动画",
        "剧场版",
        "三次元",
        "音乐",
        "游戏",
    )

    private val FORBIDDEN_CATEGORY_TOKENS = listOf(
        "calendar",
        "seasonal",
        "anime",
        "novel",
        "movie",
        "ova",
        "tv",
        "real",
        "music",
        "game",
        "tmdb_",
        "simkl_",
    )

    private val NON_MANGA_GENRE_FORMAT_TOKENS = setOf(
        "NOVEL",
        "LIGHT NOVEL",
        "LIGHT_NOVEL",
        "WEB NOVEL",
        "WEB_NOVEL",
        "RANOBE",
        "小说",
        "轻小说",
        "画集",
        "ANIME",
        "TV",
        "MOVIE",
        "FILM",
        "OVA",
        "ONA",
        "REAL",
        "动画",
        "剧场版",
        "三次元",
    )

    private val NON_MANGA_FILE_EXTENSIONS = listOf(
        ".mp4",
        ".mkv",
        ".webm",
        ".ts",
        ".avi",
        ".m3u8",
        ".mov",
        ".flv",
        ".epub",
        ".txt",
        ".fb2",
        ".mobi",
        ".azw",
        ".azw3",
    )

    val allowedLocalContentTypes: Set<ContentType> = ContentType.entries
        .filterTo(linkedSetOf()) { it.contentFamily() == ContentTypeFamily.MANGA }

    val allowedLocalContentTypeNames: List<String> = allowedLocalContentTypes.map { it.name }

    fun resolveEffectiveMode(
        storedChoice: String?,
        hasReadingHistory: Boolean,
    ): PureBrowseHomeMode = when (storedChoice?.trim()?.lowercase(Locale.US)) {
        CHOICE_LOCAL -> PureBrowseHomeMode.LOCAL
        CHOICE_SITE -> PureBrowseHomeMode.TRACKING
        else -> if (hasReadingHistory) PureBrowseHomeMode.LOCAL else PureBrowseHomeMode.TRACKING
    }

    fun resolveMangaTrackingServices(
        candidates: Iterable<ScrobblerService>,
    ): List<ScrobblerService> {
        val supported = candidates.filterTo(linkedSetOf()) { it.publicSite.supports("MANGA") }
        if (supported.isEmpty()) return emptyList()
        val ordered = ArrayList<ScrobblerService>(supported.size)
        for (preferred in PREFERRED_TRACKER_ORDER) {
            if (preferred in supported) {
                ordered += preferred
            }
        }
        for (remaining in supported) {
            if (remaining !in ordered) {
                ordered += remaining
            }
        }
        return ordered
    }

    fun isAllowedTrackingCategory(
        service: ScrobblerService,
        categoryId: String,
    ): Boolean {
        if (!service.publicSite.supports("MANGA")) return false
        val genrePrefix = mangaGenreCategoryPrefix(service)
        if (genrePrefix != null && categoryId.startsWith(genrePrefix)) {
            val value = categoryId.removePrefix(genrePrefix).trim()
            if (value.isEmpty()) return false
            val upperValue = value.uppercase(Locale.US)
            return upperValue !in NON_MANGA_GENRE_FORMAT_TOKENS
        }
        val lower = categoryId.lowercase(Locale.US)
        if (FORBIDDEN_CATEGORY_TOKENS.any { lower.contains(it) }) {
            return false
        }
        return TrackingDiscoveryScopeResolver.isCategoryVisibleInTab(
            categoryId = categoryId,
            service = service,
            tab = BrowseGroupTab.Content,
        )
    }

    fun mangaGenreCategoryPrefix(service: ScrobblerService): String? = when (service) {
        ScrobblerService.BANGUMI -> BANGUMI_MANGA_TAG_PREFIX
        ScrobblerService.ANILIST -> ANILIST_MANGA_GENRE_PREFIX
        ScrobblerService.KITSU -> KITSU_MANGA_GENRE_PREFIX
        ScrobblerService.SHIKIMORI -> SHIKIMORI_MANGA_GENRE_PREFIX
        ScrobblerService.MANGAUPDATES -> MANGAUPDATES_MANGA_GENRE_PREFIX
        else -> null
    }

    /**
     * Resolves the iOS-aligned manga-only category/genre list (`类别列表`) for [service],
     * backed by `TrackingDiscoveryCatalog` (for sites with native GENRE/FORMAT options) and
     * strictly manga-only MAL ranking formats. Video-only sites always return empty.
     */
    fun resolveMangaCategoryList(service: ScrobblerService): List<PureTrackingCategoryEntry> {
        if (!service.publicSite.supports("MANGA")) return emptyList()
        if (service == ScrobblerService.MAL) {
            return listOf(
                PureTrackingCategoryEntry(service, "manga_manga", "manga", "日漫 · Manga"),
                PureTrackingCategoryEntry(service, "manga_manhwa", "manhwa", "韩漫 · Manhwa"),
                PureTrackingCategoryEntry(service, "manga_manhua", "manhua", "国漫 · Manhua"),
                PureTrackingCategoryEntry(service, "manga_oneshots", "oneshots", "短篇 · One-shots"),
                PureTrackingCategoryEntry(service, "manga_doujin", "doujin", "同人 · Doujinshi"),
                PureTrackingCategoryEntry(service, "manga_bypopularity", "bypopularity", "人气榜"),
                PureTrackingCategoryEntry(service, "manga_favorite", "favorite", "收藏榜"),
            ).filter { isAllowedTrackingCategory(service, it.categoryId) }
        }
        val prefix = mangaGenreCategoryPrefix(service) ?: return emptyList()
        val section = TrackingDiscoveryCatalog.sections(service.id, "MANGA")
            .firstOrNull {
                (it.parameter == TrackingSectionParameter.GENRE || it.parameter == TrackingSectionParameter.FORMAT) &&
                    it.options.isNotEmpty()
            }
            ?: return emptyList()
        return section.options.mapNotNull { option ->
            val categoryId = prefix + option.value
            if (!isAllowedTrackingCategory(service, categoryId)) return@mapNotNull null
            PureTrackingCategoryEntry(
                service = service,
                categoryId = categoryId,
                value = option.value,
                title = option.title,
            )
        }
    }

    private val DISTINCT_RAIL_STYLE_PRIORITY = listOf(
        PureBrowseRailStyle.FEATURED_MIX,
        PureBrowseRailStyle.EDITORIAL_WIDE,
        PureBrowseRailStyle.RANKED_CHART,
        PureBrowseRailStyle.IMMERSIVE_POSTER,
        PureBrowseRailStyle.COMPACT_COVER_WALL,
    )

    /**
     * Assigns varied visual rail styles across a tracking site's discovery shelves:
     * - Guarantees 100% distinct styles with ZERO repeats across the first 5 rails (one per
     *   [PureBrowseRailStyle] silhouette) so consecutive shelves differ starkly in shape,
     *   orientation, and card scale.
     * - Guarantees no two adjacent rails repeat the same style even on sites with 6+ rails.
     */
    fun resolveTrackingRailStyles(categoryIds: List<String>): List<PureBrowseRailStyle> {
        if (categoryIds.isEmpty()) return emptyList()
        val total = categoryIds.size
        val styles = ArrayList<PureBrowseRailStyle>(total)
        val usedInFirstCycle = LinkedHashSet<PureBrowseRailStyle>(DISTINCT_RAIL_STYLE_PRIORITY.size)
        var previous: PureBrowseRailStyle? = null

        categoryIds.forEachIndexed { index, rawId ->
            val id = rawId.lowercase(Locale.US)
            val isLastOfFourOrMore = total >= 4 && index == total - 1
            val preferred = when {
                index == 0 -> PureBrowseRailStyle.FEATURED_MIX
                isLastOfFourOrMore && isAllTimeOrFinalWallCategory(id) -> PureBrowseRailStyle.COMPACT_COVER_WALL
                isEditorialWideCategory(id) -> PureBrowseRailStyle.EDITORIAL_WIDE
                isRankedChartCategory(id) -> PureBrowseRailStyle.RANKED_CHART
                isLastOfFourOrMore -> PureBrowseRailStyle.COMPACT_COVER_WALL
                index == 1 -> PureBrowseRailStyle.EDITORIAL_WIDE
                else -> PureBrowseRailStyle.IMMERSIVE_POSTER
            }

            val resolved = if (index < DISTINCT_RAIL_STYLE_PRIORITY.size) {
                if (preferred !in usedInFirstCycle) {
                    preferred
                } else {
                    DISTINCT_RAIL_STYLE_PRIORITY.first { it !in usedInFirstCycle }
                }
            } else if (preferred == previous) {
                when (preferred) {
                    PureBrowseRailStyle.FEATURED_MIX -> PureBrowseRailStyle.EDITORIAL_WIDE
                    PureBrowseRailStyle.EDITORIAL_WIDE -> PureBrowseRailStyle.RANKED_CHART
                    PureBrowseRailStyle.RANKED_CHART -> PureBrowseRailStyle.IMMERSIVE_POSTER
                    PureBrowseRailStyle.IMMERSIVE_POSTER -> PureBrowseRailStyle.EDITORIAL_WIDE
                    PureBrowseRailStyle.COMPACT_COVER_WALL -> PureBrowseRailStyle.EDITORIAL_WIDE
                }
            } else {
                preferred
            }

            if (index < DISTINCT_RAIL_STYLE_PRIORITY.size) {
                usedInFirstCycle += resolved
            }
            styles += resolved
            previous = resolved
        }
        return styles
    }

    /**
     * Orders a manga tracking site's rails so that "最近热门" (trending / recently popular) sits
     * at the very top, OR directly below the site's recent-releases rail (`近期出版 / 漫画新刊 / 最近更新`)
     * whenever the site provides one.
     */
    fun <T> orderPureTrackingCategories(
        service: ScrobblerService,
        categories: List<T>,
        idSelector: (T) -> String,
    ): List<T> {
        if (categories.size <= 1) return categories
        val recentId = recentReleasesCategoryId(service)
        val hotId = recentHotCategoryId(service)
        val recentItem = recentId?.let { target -> categories.firstOrNull { idSelector(it) == target } }
        val hotItem = hotId?.let { target -> categories.firstOrNull { idSelector(it) == target } }
        if (recentItem == null && hotItem == null) return categories

        val prioritized = ArrayList<T>(categories.size)
        val prioritizedIds = HashSet<String>()
        if (recentItem != null && prioritizedIds.add(idSelector(recentItem))) {
            prioritized += recentItem
        }
        if (hotItem != null && prioritizedIds.add(idSelector(hotItem))) {
            prioritized += hotItem
        }
        for (item in categories) {
            if (idSelector(item) !in prioritizedIds) {
                prioritized += item
            }
        }
        return prioritized
    }

    fun recentReleasesCategoryId(service: ScrobblerService): String? = when (service) {
        ScrobblerService.BANGUMI -> BANGUMI_MANGA_RECENT
        ScrobblerService.ANILIST -> "al_manga_recent"
        ScrobblerService.MANGAUPDATES -> "mu_updated"
        else -> null
    }

    fun recentHotCategoryId(service: ScrobblerService): String? = when (service) {
        ScrobblerService.BANGUMI -> BANGUMI_MANGA_HEAT
        ScrobblerService.ANILIST -> "al_manga_trending"
        ScrobblerService.MAL -> "manga_bypopularity"
        ScrobblerService.KITSU -> "trending_manga"
        ScrobblerService.SHIKIMORI -> SHIKIMORI_MANGA_TRENDING
        ScrobblerService.MANGAUPDATES -> MU_MANGA_WEEKLY
        ScrobblerService.MANGABAKA -> "mb_manga_trending"
        ScrobblerService.COMICK -> "comick_manga_weekly"
        else -> null
    }

    /**
     * Builds up to [limit] deduplicated hero carousel slides by round-robin interleaving across
     * every loaded list/rail on the current Browse page.
     */
    fun <T, K> buildRoundRobinHeroItems(
        lists: List<List<T>>,
        limit: Int = HERO_CAROUSEL_LIMIT,
        keySelector: (T) -> K,
    ): List<T> {
        if (limit <= 0 || lists.isEmpty()) return emptyList()
        val nonEmpty = lists.filter { it.isNotEmpty() }
        if (nonEmpty.isEmpty()) return emptyList()
        val result = ArrayList<T>(minOf(limit, nonEmpty.sumOf { it.size }))
        val seen = HashSet<K>()
        val maxLen = nonEmpty.maxOf { it.size }
        for (col in 0 until maxLen) {
            for (list in nonEmpty) {
                if (col < list.size) {
                    val item = list[col]
                    if (seen.add(keySelector(item))) {
                        result += item
                        if (result.size >= limit) return result
                    }
                }
            }
        }
        return result
    }

    private fun isAllTimeOrFinalWallCategory(id: String): Boolean =
        id.contains("rank") ||
            id.contains("rating") ||
            id.contains("score") ||
            id.contains("popular") ||
            id.contains("manhwa") ||
            id.contains("title")

    private fun isEditorialWideCategory(id: String): Boolean =
        id.contains("heat") ||
            id.contains("trending") ||
            id.contains("recent") ||
            id.contains("updated") ||
            id.contains("weekly") ||
            id.contains("manhwa") ||
            id.contains("manhua") ||
            id.contains("oneshot")

    private fun isRankedChartCategory(id: String): Boolean =
        id.contains("rank") ||
            id.contains("score") ||
            id.contains("rating") ||
            id.contains("completed") ||
            id.contains("favorite") ||
            id.contains("favourite") ||
            id == "manga_all"

    fun isAllowedTrackingItem(item: TrackingSiteItem): Boolean {
        if (!item.service.publicSite.supports("MANGA")) return false
        when (item.resolveCardContentType()) {
            ContentType.NOVEL,
            ContentType.HENTAI_NOVEL,
            ContentType.VIDEO,
            ContentType.HENTAI_VIDEO,
            -> return false
            else -> Unit
        }
        val mediaToken = item.mediaType.orEmpty().uppercase(Locale.US)
        if (mediaToken.isNotBlank() && NON_MANGA_MEDIA_TOKENS.any { mediaToken.contains(it) }) {
            return false
        }
        val subtitleToken = item.subtitle.orEmpty().uppercase(Locale.US)
        if (subtitleToken.isNotBlank() && hasExplicitNonMangaToken(subtitleToken)) {
            return false
        }
        val url = item.url.orEmpty().lowercase(Locale.US)
        if (url.contains("/anime/") || url.contains("/animes/") || url.contains("/ranobe/") ||
            url.contains("/movie/") || url.contains("/tv/")
        ) {
            return false
        }
        return true
    }

    private fun hasExplicitNonMangaToken(upperText: String): Boolean {
        val segments = upperText.split('·', '/', '|', ',', '(', ')')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        return segments.any { segment ->
            segment in setOf(
                "NOVEL",
                "LIGHT NOVEL",
                "LIGHT_NOVEL",
                "WEB NOVEL",
                "WEB_NOVEL",
                "RANOBE",
                "小说",
                "轻小说",
                "画集",
                "ANIME",
                "TV",
                "TV SHORT",
                "TV SPECIAL",
                "MOVIE",
                "OVA",
                "ONA",
                "MUSIC",
                "GAME",
                "REAL",
                "动画",
                "剧场版",
                "三次元",
            )
        }
    }

    fun isAllowedLocalContentType(contentType: ContentType): Boolean =
        contentType.contentFamily() == ContentTypeFamily.MANGA

    fun isAllowedLocalManga(content: Content): Boolean {
        if (!isAllowedLocalContentType(content.source.getContentType())) {
            return false
        }
        val lowerUrl = content.url.lowercase(Locale.US)
        if (lowerUrl.startsWith("file://") || lowerUrl.startsWith("content://")) {
            if (lowerUrl.contains("/video/") || lowerUrl.contains("/novel/")) {
                return false
            }
            if (NON_MANGA_FILE_EXTENSIONS.any { lowerUrl.endsWith(it) }) {
                return false
            }
        }
        return true
    }

    private val DISALLOWED_PURE_SUGGESTION_SOURCE_PREFIXES = listOf(
        "LOCAL_",
        "JSON_",
        "ANIYOMI_",
        "IREADER_",
        "CLOUDSTREAM_",
        "TSUNDOKU_",
        "TRACKING_",
        "content:",
    )

    fun isAllowedPureSuggestionSource(source: ContentSource): Boolean {
        val unwrapped = source.unwrap()
        if (unwrapped.isLocal || unwrapped == UnknownContentSource || unwrapped == TestContentSource) {
            return false
        }
        if (unwrapped is ExternalContentSource) {
            return false
        }
        val name = unwrapped.name
        if (name.isBlank() || DISALLOWED_PURE_SUGGESTION_SOURCE_PREFIXES.any { name.startsWith(it) }) {
            return false
        }
        if (!isAllowedLocalContentType(unwrapped.getContentType())) {
            return false
        }
        return when (unwrapped) {
            is org.skepsun.kototoro.mihon.model.MihonMangaSource -> true
            is org.skepsun.kototoro.core.extensions.PluginContentSource -> true
            is org.skepsun.kototoro.core.parser.kotatsu.KotatsuParserSource ->
                unwrapped.delegate is org.skepsun.kototoro.core.extensions.PluginMangaSource
            is org.skepsun.kototoro.core.jsonsource.JsonContentSource,
            is org.skepsun.kototoro.aniyomi.model.AniyomiAnimeSource,
            is org.skepsun.kototoro.ireader.model.IReaderMangaSource,
            is org.skepsun.kototoro.cloudstream.model.CloudstreamSource,
            -> false
            else -> true
        }
    }

    fun isAllowedPureSuggestion(content: Content): Boolean =
        isAllowedLocalManga(content) && isAllowedPureSuggestionSource(content.source)

    fun filterPureSuggestionSources(
        sources: List<ContentSource>,
        isPure: Boolean,
    ): List<ContentSource> = if (!isPure) {
        sources
    } else {
        sources.filter(::isAllowedPureSuggestionSource)
    }

    /**
     * Filters real on-device recommendations from [org.skepsun.kototoro.suggestions.domain.SuggestionRepository]
     * for Kototoro Pure:
     * - strictly online manga JAR/Mihon sources ([ContentTypeFamily.MANGA]);
     * - strictly excludes works already in the user's favourites;
     * - respects currently enabled online sources (once loaded), the single 18+ toggle, and global tag blacklist.
     */
    fun filterPureRecommendations(
        suggestions: List<Content>,
        favouriteIds: Set<Long>,
        enabledOnlineSourceNames: Set<String>?,
        isNsfwDisabled: Boolean,
        blacklist: GlobalTagBlacklist,
    ): List<Content> {
        if (suggestions.isEmpty()) return emptyList()
        return suggestions.asSequence()
            .filter { content ->
                content.id !in favouriteIds &&
                    isAllowedPureSuggestion(content) &&
                    (enabledOnlineSourceNames == null || content.source.name in enabledOnlineSourceNames) &&
                    (!isNsfwDisabled || (!content.isNsfw() && !content.source.isNsfw())) &&
                    content !in blacklist
            }
            .distinctBy { it.id }
            .toList()
    }

    fun shouldAutoTriggerSuggestions(
        isInitialized: Boolean,
        alreadyAutoTriggered: Boolean,
        suggestionsEmpty: Boolean,
        isWorkerRunning: Boolean,
        hasEnabledOnlineMangaSources: Boolean,
        hasLibrarySignal: Boolean,
    ): Boolean = isInitialized &&
        !alreadyAutoTriggered &&
        suggestionsEmpty &&
        !isWorkerRunning &&
        hasEnabledOnlineMangaSources &&
        hasLibrarySignal

    fun <T> rotateSuggestionsWindow(
        items: List<T>,
        rotationStep: Int,
        limit: Int,
    ): List<T> {
        if (items.isEmpty() || limit <= 0) return emptyList()
        if (items.size <= limit || rotationStep <= 0) return items.take(limit)
        val stride = (limit / 2).coerceAtLeast(1)
        val start = (rotationStep * stride) % items.size
        return List(minOf(limit, items.size)) { idx ->
            items[(start + idx) % items.size]
        }
    }

    /**
     * Ranks local favourite manga for Pure's "猜你喜欢 / 书架精选" shelf:
     * prioritizes manga sharing tags with recently read manga, while excluding titles already
     * highlighted at the top of Continue Reading when enough other manga exist.
     */
    fun rankLocalLibraryPicks(
        favourites: List<Content>,
        recentHistory: List<Content>,
        limit: Int = 18,
    ): List<Content> {
        if (limit <= 0) return emptyList()
        val mangaFavourites = favourites
            .filter(::isAllowedLocalManga)
            .distinctBy { it.id }
        if (mangaFavourites.isEmpty()) return emptyList()

        val tagWeights = LinkedHashMap<String, Int>()
        recentHistory.filter(::isAllowedLocalManga).forEachIndexed { index, item ->
            val weight = (12 - index).coerceAtLeast(1)
            for (tag in item.tags) {
                val key = tag.title.trim().lowercase(Locale.US)
                if (key.isNotEmpty()) {
                    tagWeights[key] = (tagWeights[key] ?: 0) + weight
                }
            }
        }

        val recentTopIds = recentHistory.take(4).mapTo(HashSet()) { it.id }
        val nonRecent = mangaFavourites.filterNot { it.id in recentTopIds }
        val pool = if (nonRecent.size >= 3) nonRecent else mangaFavourites

        if (tagWeights.isEmpty()) {
            return pool.take(limit)
        }
        return pool
            .withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<Content>> { (_, content) ->
                    content.tags.sumOf { tag ->
                        tagWeights[tag.title.trim().lowercase(Locale.US)] ?: 0
                    }
                }.thenBy { it.index },
            )
            .map { it.value }
            .take(limit)
    }
}
