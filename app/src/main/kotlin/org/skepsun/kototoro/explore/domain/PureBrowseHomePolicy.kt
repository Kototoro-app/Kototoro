package org.skepsun.kototoro.explore.domain

import org.skepsun.kototoro.core.model.ContentTypeFamily
import org.skepsun.kototoro.core.model.contentFamily
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.tracking.discovery.domain.TrackingDiscoveryScopeResolver
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteItem
import org.skepsun.kototoro.tracking.discovery.domain.resolveCardContentType
import java.util.Locale

enum class PureBrowseHomeMode {
    LOCAL,
    TRACKING,
}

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

    const val BANGUMI_MANGA_HEAT = "bangumi_manga_heat"
    const val BANGUMI_MANGA_RECENT = "bangumi_manga_recent"
    const val BANGUMI_MANGA_COMPLETED = "bangumi_manga_completed"
    const val BANGUMI_MANGA_RANK = "bangumi_manga_rank"

    val bangumiPureMangaCategories: List<String> = listOf(
        BANGUMI_MANGA_HEAT,
        BANGUMI_MANGA_RECENT,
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
