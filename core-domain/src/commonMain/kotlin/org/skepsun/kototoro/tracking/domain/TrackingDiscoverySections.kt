package org.skepsun.kototoro.tracking.domain

private typealias Time = TrackingSectionTimeliness

/** What a section asks of the reader before it can load. */
enum class TrackingSectionParameter {
    /** Nothing: the section loads as it is. */
    NONE,

    /** A local date: today's schedule, or the day a recent window ends. Defaults to today. */
    DATE,

    /** A broadcast season (year + winter/spring/summer/fall). Defaults to the current or next season. */
    SEASON,

    /** One of [TrackingDiscoverySection.options]: a genre, tag or category. */
    GENRE,

    /** One of [TrackingDiscoverySection.options]: a publication or translation status. */
    STATUS,

    /** One of [TrackingDiscoverySection.options]: a publication format (manga, manhwa…). */
    FORMAT,
}

/** How time-bound a section's order is, most time-bound first; the order ranks sections for the home page. */
enum class TrackingSectionTimeliness {
    /** One day's release schedule. */
    DAILY,

    /** Activity of the past hour. */
    HOURLY,

    /** A stated recent window: today's trend, the past week or 30 days, a release month. */
    RECENT,

    /** A trend the site computes over a period it does not state. */
    SITE_TRENDING,

    /** Airing or running now, or the current season. */
    CURRENT,

    /** Announced for an upcoming season or date. */
    UPCOMING,

    /** A catalog the reader narrows (genre, status, format, past season); not a ranking of its own. */
    CATALOG,

    /** An all-time popularity or score chart. */
    ALL_TIME,
}

data class TrackingSectionOption(val value: String, val title: String)

/**
 * One native discovery section of a tracking site, as `core-net`'s `PublicTrackingApi.sectionPage` serves it
 * ([sectionId] is its `TrackingQuery.sectionId`). [title] and [note] are Chinese source text the platforms localize;
 * [note] states the section's basis whenever the title alone could overstate it (all-time charts, filtering inside a
 * chart page, undocumented trend periods, sparse feeds).
 */
data class TrackingDiscoverySection(
    val sectionId: String,
    val site: Int,
    val mediaKinds: Set<String>,
    val title: String,
    val parameter: TrackingSectionParameter,
    val timeliness: TrackingSectionTimeliness,
    val paged: Boolean,
    val note: String? = null,
    /** SIMKL's catalog of the section (`anime`, `tv` or `movies`); null on the other sites. */
    val simklType: String? = null,
    /** TMDB's catalog mode (`live` for live-action movies/shows, `anime` for animation); null elsewhere. */
    val tmdbMode: String? = null,
    val options: List<TrackingSectionOption> = emptyList(),
) {
    val isSchedule: Boolean get() = sectionId.startsWith(TrackingDiscoveryCatalog.CALENDAR)
    val isAllTime: Boolean get() = timeliness == TrackingSectionTimeliness.ALL_TIME

    /** Whether it can load without a choice from the reader (dates and seasons default to today's). */
    val loadsByDefault: Boolean get() = parameter !in listOf(
        TrackingSectionParameter.GENRE, TrackingSectionParameter.STATUS, TrackingSectionParameter.FORMAT,
    ) && timeliness != TrackingSectionTimeliness.CATALOG

    /**
     * Whether its works may lead the page's immersive header: today's schedule or a chart limited to a period the site
     * itself states. All-time charts, undocumented trends and catalogs never lead.
     */
    val canLeadHero: Boolean get() = timeliness in listOf(
        TrackingSectionTimeliness.DAILY, TrackingSectionTimeliness.HOURLY, TrackingSectionTimeliness.RECENT,
    )
}

/**
 * The native sections of the tracking sites per media kind, in each site's own order. IDs and site numbers match
 * `core-net` (`TrackingSectionIds`, `PublicTrackingSite`); sections without a stable public API are left out.
 */
object TrackingDiscoveryCatalog {
    const val SHIKIMORI = 1
    const val ANILIST = 2
    const val MAL = 3
    const val KITSU = 4
    const val BANGUMI = 5
    const val MANGAUPDATES = 6
    const val SIMKL = 7
    const val MANGABAKA = 8
    const val TMDB = 9
    const val DOUBAN = 10
    const val COMICK = 11

    const val CALENDAR = "calendar"
    const val CALENDAR_TV = "calendar_tv"
    const val CALENDAR_MOVIES = "calendar_movies"
    const val POPULAR = "popular"
    const val RATING = "rating"
    const val RECENT_HEAT = "recent_heat"
    const val NEW_RELEASES = "new_releases"
    const val TAG = "tag"
    const val GENRE = "genre"
    const val STATUS = "status"
    const val FORMAT = "format"
    const val TRENDING = "trending"
    const val TRENDING_TV = "trending_tv"
    const val TRENDING_MOVIES = "trending_movies"
    const val SEASON = "season"
    const val NEXT_SEASON = "next_season"
    const val SEASON_ARCHIVE = "season_archive"
    const val RECENT_START = "recent_start"
    const val AIRING = "airing"
    const val AIRING_TV = "airing_tv"
    const val UPCOMING = "upcoming"
    const val LIGHT_NOVELS = "light_novels"
    const val RELEASES = "releases"
    const val WEEKLY = "weekly"
    const val PREMIERES = "premieres"
    const val PREMIERES_TV = "premieres_tv"
    const val BEST = "best"
    const val BEST_TV = "best_tv"
    const val CATALOG = "catalog"
    const val CATALOG_TV = "catalog_tv"
    const val CATALOG_MOVIES = "catalog_movies"
    const val NOW_PLAYING = "now_playing"
    const val GLOBAL_TV = "global_tv"
    const val AIRING_ANIME = "airing_anime"
    const val ANIME_TV = "anime_tv"
    const val ANIME_MOVIES = "anime_movies"
    const val ANIME_RATING = "anime_rating"

    private const val MANGA = "MANGA"
    private const val NOVEL = "NOVEL"
    private const val VIDEO = "VIDEO"

    /** The site's sections for [mediaKind], in display order; empty when the site does not cover the kind. */
    fun sections(site: Int, mediaKind: String): List<TrackingDiscoverySection> =
        all.filter { it.site == site && mediaKind in it.mediaKinds }

    fun section(site: Int, mediaKind: String, sectionId: String): TrackingDiscoverySection? =
        sections(site, mediaKind).firstOrNull { it.sectionId == sectionId }

    private val bangumiAnimeTags = listOf("原创", "漫画改", "小说改", "游戏改", "恋爱", "奇幻", "科幻", "日常", "搞笑",
        "校园", "战斗", "悬疑", "治愈", "百合", "运动", "音乐").map { TrackingSectionOption(it, it) }
    private val bangumiBookTags = listOf("恋爱", "奇幻", "科幻", "日常", "搞笑", "校园", "战斗", "悬疑", "推理", "治愈",
        "百合", "后宫", "异世界", "历史").map { TrackingSectionOption(it, it) }
    private val anilistGenres = listOf("Action", "Adventure", "Comedy", "Drama", "Fantasy", "Horror", "Mahou Shoujo",
        "Mecha", "Music", "Mystery", "Psychological", "Romance", "Sci-Fi", "Slice of Life", "Sports", "Supernatural",
        "Thriller").map { TrackingSectionOption(it, it) }
    private val kitsuCategories = listOf("action" to "Action", "adventure" to "Adventure", "comedy" to "Comedy",
        "drama" to "Drama", "fantasy" to "Fantasy", "historical" to "Historical", "horror" to "Horror",
        "isekai" to "Isekai", "mecha" to "Mecha", "music" to "Music", "mystery" to "Mystery",
        "psychological" to "Psychological", "romance" to "Romance", "science-fiction" to "Science Fiction",
        "slice-of-life" to "Slice of Life", "sports" to "Sports", "supernatural" to "Supernatural",
        "thriller" to "Thriller").map { TrackingSectionOption(it.first, it.second) }

    /** Shikimori's manga genre IDs, which its ranobe catalog shares. */
    private val shikimoriGenres = listOf(56 to "Action", 68 to "Adventure", 49 to "Comedy", 50 to "Drama",
        57 to "Fantasy", 69 to "Historical", 80 to "Horror", 66 to "Martial Arts", 46 to "Mystery",
        67 to "Psychological", 62 to "Romance", 60 to "School", 53 to "Sci-Fi", 54 to "Slice of Life",
        76 to "Sports", 48 to "Supernatural",
        81 to "Thriller", 544 to "Gourmet", 542 to "Work Life",
    ).map { TrackingSectionOption(it.first.toString(), it.second) }
    private val shikimoriStatuses = listOf("ongoing" to "连载中", "released" to "已完结", "anons" to "未开始",
        "paused" to "暂停", "discontinued" to "已中止").map { TrackingSectionOption(it.first, it.second) }
    private val malStatuses = listOf("publishing" to "连载中", "finished" to "已完结")
        .map { TrackingSectionOption(it.first, it.second) }
    private val muGenres = listOf("Action", "Adventure", "Comedy", "Drama", "Fantasy", "Historical", "Horror",
        "Martial Arts", "Mystery", "Psychological", "Romance", "School Life", "Sci-fi", "Slice of Life", "Sports",
        "Supernatural", "Tragedy").map { TrackingSectionOption(it, it) }
    private val muStatuses = listOf("completed" to "翻译已完结", "scanlated" to "有英文翻译", "oneshots" to "单篇")
        .map { TrackingSectionOption(it.first, it.second) }
    private val muFormats = listOf("Manga", "Manhwa", "Manhua", "OEL").map { TrackingSectionOption(it, it) }
    private val tmdbGenres = listOf(
        "16" to "动画", "28" to "动作", "12" to "冒险", "35" to "喜剧", "80" to "犯罪", "99" to "纪录片",
        "18" to "剧情", "10751" to "家庭", "14" to "奇幻", "36" to "历史", "27" to "恐怖", "9648" to "悬疑",
        "10749" to "爱情", "878" to "科幻", "53" to "惊悚", "10752" to "战争",
    ).map { TrackingSectionOption(it.first, it.second) }
    private val doubanVideoGenres = listOf("热门", "动画", "悬疑", "剧情", "喜剧", "动作", "奇幻", "爱情", "纪录片")
        .map { TrackingSectionOption(it, it) }
    private val doubanNovelGenres = listOf("小说", "轻小说", "科幻", "推理", "奇幻", "武侠", "历史", "散文")
        .map { TrackingSectionOption(it, it) }
    private val doubanMangaGenres = listOf("日漫", "国漫", "绘本", "科幻", "悬疑", "治愈", "搞笑")
        .map { TrackingSectionOption(it, it) }

    private const val ALL_TIME_NOTE = "全时期榜单，不代表近期热度"

    private val all: List<TrackingDiscoverySection> = buildList {
        fun section(
            site: Int, id: String, kinds: Set<String>, title: String,
            parameter: TrackingSectionParameter = TrackingSectionParameter.NONE,
            timeliness: Time, paged: Boolean = true, note: String? = null,
            simklType: String? = null, tmdbMode: String? = null, options: List<TrackingSectionOption> = emptyList(),
        ) = add(
            TrackingDiscoverySection(
                id, site, kinds, title, parameter, timeliness, paged, note, simklType, tmdbMode, options,
            ),
        )

        val books = setOf(MANGA, NOVEL)
        val video = setOf(VIDEO)
        val manga = setOf(MANGA)
        val novel = setOf(NOVEL)
        val day = TrackingSectionParameter.DATE
        val season = TrackingSectionParameter.SEASON
        val genre = TrackingSectionParameter.GENRE
        val status = TrackingSectionParameter.STATUS

        // Bangumi: the site's own "注目" ranking is private, so the recent section ranks by collections.
        section(BANGUMI, CALENDAR, video, "每日放送", day, Time.DAILY, paged = false,
            note = "Bangumi 的每周排期，不代表当日一定有新集")
        section(BANGUMI, NEW_RELEASES, manga, "漫画新刊", day, Time.RECENT,
            note = "近 30 日已发售的作品，按发售日期排序；预约不显示")
        section(BANGUMI, NEW_RELEASES, novel, "小说新刊", day, Time.RECENT,
            note = "近 30 日已发售的作品，按发售日期排序；预约不显示")
        section(BANGUMI, RECENT_HEAT, video, "近期注目", day, Time.RECENT, note = "近 30 日开播的作品，按收藏人数排序")
        section(BANGUMI, RECENT_HEAT, books, "近期注目", day, Time.RECENT, note = "近 30 日发售的作品，按收藏人数排序")
        section(BANGUMI, RATING, video, "动画排行", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE)
        section(BANGUMI, RATING, manga, "漫画排行", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE)
        section(BANGUMI, RATING, novel, "小说排行", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE)
        section(BANGUMI, TAG, video, "标签", genre, Time.CATALOG, note = "按收藏人数排序", options = bangumiAnimeTags)
        section(BANGUMI, TAG, books, "标签", genre, Time.CATALOG, note = "按收藏人数排序", options = bangumiBookTags)

        // AniList: manga sections exclude novels and novel sections keep only the NOVEL format.
        section(ANILIST, CALENDAR, video, "每日放送", day, Time.DAILY, paged = false)
        section(ANILIST, TRENDING, video, "近期趋势", timeliness = Time.HOURLY, note = "按过去一小时的站内活动排序")
        section(ANILIST, TRENDING, manga, "近期趋势", timeliness = Time.HOURLY, note = "按过去一小时的站内活动排序，不含小说")
        section(ANILIST, TRENDING, novel, "近期趋势", timeliness = Time.HOURLY, note = "按过去一小时的站内活动排序，仅小说")
        section(ANILIST, SEASON, video, "本季热门", season, Time.CURRENT, note = "按人气排序")
        section(ANILIST, NEXT_SEASON, video, "下季预告", season, Time.UPCOMING, note = "按人气排序")
        section(ANILIST, RECENT_START, books, "近期首发", day, Time.RECENT, note = "近 90 天开始连载或发行，按人气排序")
        section(ANILIST, POPULAR, books, "热门", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE)
        section(ANILIST, RATING, video, "高分榜", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE)
        section(ANILIST, RATING, books, "高分榜", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE)
        section(ANILIST, GENRE, books, "题材", genre, Time.CATALOG, note = "按人气排序", options = anilistGenres)

        // MyAnimeList: the official API has no publishing/finished charts; that section filters a chart page.
        section(MAL, SEASON, video, "本季动画", season, Time.CURRENT, note = "含跨季续播的作品，按加入列表人数排序")
        section(MAL, AIRING, video, "热播", timeliness = Time.CURRENT, note = "MyAnimeList 的放送中作品排行")
        section(MAL, UPCOMING, video, "即将开播", timeliness = Time.UPCOMING, note = "MyAnimeList 的即将放送排行")
        section(MAL, SEASON_ARCHIVE, video, "季度档案", season, Time.CATALOG, note = "含跨季续播的作品，按加入列表人数排序")
        section(MAL, RATING, video, "Top Anime", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE)
        section(MAL, RATING, manga, "Top Manga", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE)
        section(MAL, LIGHT_NOVELS, novel, "Top Light Novels", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE)
        section(MAL, POPULAR, manga, "人气榜", timeliness = Time.ALL_TIME, note = "全时期加入列表人数排行")
        section(MAL, RATING, novel, "小说高分", timeliness = Time.ALL_TIME,
            note = "合并轻小说与小说两个全时期评分榜")
        section(MAL, POPULAR, novel, "小说热门", timeliness = Time.ALL_TIME,
            note = "MyAnimeList 没有小说人气榜：取两个评分榜各半页，按加入列表人数排序")
        section(MAL, STATUS, manga, "连载状态", status, Time.CATALOG,
            note = "在人气榜当前页内筛选，每页可能少于 20 部", options = malStatuses)
        section(MAL, STATUS, novel, "连载状态", status, Time.CATALOG,
            note = "在 Light Novels 评分榜当前页内筛选，每页可能少于 20 部", options = malStatuses)

        // Kitsu: trending is one list over a period Kitsu does not state; it has none for novels.
        section(KITSU, TRENDING, video, "近期趋势", timeliness = Time.SITE_TRENDING, paged = false,
            note = "Kitsu 的趋势列表，站点未说明统计时段")
        section(KITSU, TRENDING, manga, "近期趋势", timeliness = Time.SITE_TRENDING, paged = false,
            note = "Kitsu 的趋势列表，站点未说明统计时段，不含小说")
        section(KITSU, GENRE, video, "分类", genre, Time.CATALOG, note = "按人气排序", options = kitsuCategories)
        section(KITSU, GENRE, manga, "漫画分类", genre, Time.CATALOG, note = "仅漫画、韩漫、国漫等，按人气排序",
            options = kitsuCategories)
        section(KITSU, GENRE, novel, "小说分类", genre, Time.CATALOG, note = "仅小说，按人气排序", options = kitsuCategories)
        section(KITSU, POPULAR, video + books, "全时人气", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE)
        section(KITSU, RATING, video + books, "高评分", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE)

        // Shikimori: novels come from the separate ranobe catalog.
        section(SHIKIMORI, CALENDAR, video, "放送日历", day, Time.DAILY, paged = false, note = "按下一集的播出时间")
        section(SHIKIMORI, AIRING, video, "在播", timeliness = Time.CURRENT, note = "按人气排序")
        section(SHIKIMORI, SEASON, video, "本季", season, Time.CURRENT, note = "按人气排序")
        section(SHIKIMORI, RATING, video, "Top 动画", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE)
        section(SHIKIMORI, POPULAR, books, "人气", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE)
        section(SHIKIMORI, RATING, books, "评分", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE)
        section(SHIKIMORI, GENRE, books, "题材", genre, Time.CATALOG, note = "按人气排序", options = shikimoriGenres)
        section(SHIKIMORI, STATUS, books, "状态", status, Time.CATALOG, note = "按人气排序", options = shikimoriStatuses)

        // MangaUpdates: releases are scanlation releases, mostly manga.
        section(MANGAUPDATES, RELEASES, manga, "近期发布", day, Time.RECENT,
            note = "近 7 天登记的翻译发布（以英文为主），每个系列只列一次")
        section(MANGAUPDATES, RELEASES, novel, "近期发布中的小说", day, Time.RECENT,
            note = "发布流以漫画为主，这里只列其中的小说，数量可能很少")
        section(MANGAUPDATES, WEEKLY, books, "周榜", timeliness = Time.RECENT, note = "MangaUpdates 本周排名")
        section(MANGAUPDATES, RATING, books, "评分", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE)
        section(MANGAUPDATES, POPULAR, books, "阅读人数", timeliness = Time.ALL_TIME, note = "全时期在读人数排行")
        section(MANGAUPDATES, GENRE, books, "题材", genre, Time.CATALOG, note = "按在读人数排序", options = muGenres)
        section(MANGAUPDATES, STATUS, books, "翻译状态", status, Time.CATALOG,
            note = "MangaUpdates 的状态指英文翻译进度，不是原作连载状态", options = muStatuses)
        section(MANGAUPDATES, FORMAT, manga, "类型", TrackingSectionParameter.FORMAT, Time.CATALOG,
            note = "按在读人数排序", options = muFormats)

        // SIMKL: anime and TV each have their own lists; movies have trending, a catalog and a release calendar.
        for ((type, suffix, label) in listOf(Triple("anime", "", "动画"), Triple("tv", "_tv", "剧集"))) {
            section(SIMKL, CALENDAR + suffix, video, "每日播出 · $label", day, Time.DAILY, paged = false,
                note = "按新集的播出时间", simklType = type)
            section(SIMKL, TRENDING + suffix, video, "今日趋势 · $label", timeliness = Time.RECENT, paged = false,
                note = "SIMKL 的今日趋势", simklType = type)
            section(SIMKL, PREMIERES + suffix, video, "新首播 · $label", timeliness = Time.RECENT,
                note = "最近首播的作品，按首播日期排序", simklType = type)
            section(SIMKL, AIRING + suffix, video, "今日在播 · $label", timeliness = Time.CURRENT, paged = false,
                note = "SIMKL 时区的今日播出，按人气排序", simklType = type)
            section(SIMKL, BEST + suffix, video, "高分 · $label", timeliness = Time.ALL_TIME, paged = false,
                note = ALL_TIME_NOTE, simklType = type)
            section(SIMKL, CATALOG + suffix, video, "目录 · $label", timeliness = Time.CATALOG, simklType = type)
        }
        section(SIMKL, TRENDING_MOVIES, video, "今日趋势 · 电影", timeliness = Time.RECENT, paged = false,
            note = "SIMKL 的今日趋势", simklType = "movies")
        section(SIMKL, CALENDAR_MOVIES, video, "上映日历 · 电影", day, Time.DAILY, paged = false,
            note = "按 SIMKL 记录的上映日期，各地区可能不同", simklType = "movies")
        section(SIMKL, CATALOG_MOVIES, video, "目录 · 电影", timeliness = Time.CATALOG, simklType = "movies")

        // MangaBaka: anonymous v2 series ranking for comics and novels is native and independently paginated.
        section(MANGABAKA, TRENDING, books, "近期趋势", timeliness = Time.RECENT,
            note = "MangaBaka 近 7 日趋势")
        section(MANGABAKA, POPULAR, books, "人气榜", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE)
        section(MANGABAKA, RATING, books, "高分榜", timeliness = Time.ALL_TIME,
            note = "全时期按加权评分排序")

        // ComicK: the public top endpoint supplies one manga ranking and a seven-day trend list.
        // Anime search does not imply public anime charts, and the lists have no pagination.
        section(COMICK, WEEKLY, manga, "周榜", timeliness = Time.RECENT, paged = false,
            note = "ComicK 近 7 日趋势")
        section(COMICK, POPULAR, manga, "人气榜", timeliness = Time.SITE_TRENDING, paged = false)

        // TMDB: live-action movies/shows and anime are separated into two modes; movies and TV share one video space.
        section(TMDB, TRENDING, video, "今日趋势", timeliness = Time.RECENT, note = "TMDB 今日趋势（影视剧集）",
            tmdbMode = "live")
        section(TMDB, TRENDING_MOVIES, video, "本周趋势 · 电影", timeliness = Time.SITE_TRENDING,
            note = "TMDB 本周热门电影", tmdbMode = "live")
        section(TMDB, TRENDING_TV, video, "本周趋势 · 剧集", timeliness = Time.SITE_TRENDING,
            note = "TMDB 本周热门剧集（不含动画）", tmdbMode = "live")
        section(TMDB, AIRING, video, "今日播出 · 剧集", timeliness = Time.RECENT,
            note = "TMDB 今日播出的真人剧集", tmdbMode = "live")
        section(TMDB, NOW_PLAYING, video, "影院热映 · 电影", timeliness = Time.RECENT,
            note = "TMDB 正在影院上映的电影", tmdbMode = "live")
        section(TMDB, UPCOMING, video, "即将上映", timeliness = Time.RECENT, note = "TMDB 即将上映的电影",
            tmdbMode = "live")
        section(TMDB, POPULAR, video, "热门影视", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE, tmdbMode = "live")
        section(TMDB, RATING, video, "高分影视", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE, tmdbMode = "live")
        section(TMDB, AIRING_ANIME, video, "在播动画", day, Time.RECENT,
            note = "TMDB 今日有新集播出的日本动画", tmdbMode = "anime")
        section(TMDB, ANIME_TV, video, "热门动画 · 剧集", timeliness = Time.CURRENT,
            note = "TMDB 人气日本动画剧集", tmdbMode = "anime")
        section(TMDB, ANIME_MOVIES, video, "动画电影", timeliness = Time.CURRENT,
            note = "TMDB 人气动画电影", tmdbMode = "anime")
        section(TMDB, ANIME_RATING, video, "高分动画", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE,
            tmdbMode = "anime")
        section(TMDB, GENRE, video, "影视类型", genre, Time.CATALOG, note = "按人气排序", options = tmdbGenres)

        // Douban: public Rexxar discovery across video, novels and manga (discovery-only, no account sync).
        section(DOUBAN, NOW_PLAYING, video, "影院热映", timeliness = Time.RECENT, note = "豆瓣正在热映的电影")
        section(DOUBAN, WEEKLY, video, "一周口碑电影", timeliness = Time.SITE_TRENDING, paged = false,
            note = "豆瓣一周口碑电影榜")
        section(DOUBAN, TRENDING, video, "近期热门剧集", timeliness = Time.SITE_TRENDING, note = "豆瓣近期热门剧集")
        section(DOUBAN, GLOBAL_TV, video, "全球口碑剧集", timeliness = Time.ALL_TIME, paged = false,
            note = "豆瓣一周全球口碑剧集榜")
        section(DOUBAN, RATING, video, "豆瓣 Top250", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE)
        section(DOUBAN, GENRE, video, "影视分类", genre, Time.CATALOG, note = "按豆瓣热度排序",
            options = doubanVideoGenres)

        section(DOUBAN, NEW_RELEASES, novel, "小说最新", timeliness = Time.RECENT, note = "豆瓣小说标签最新出版")
        section(DOUBAN, TRENDING, novel, "最受关注虚构", timeliness = Time.SITE_TRENDING, note = "豆瓣最受关注虚构类图书")
        section(DOUBAN, LIGHT_NOVELS, novel, "轻小说热门", timeliness = Time.SITE_TRENDING, note = "豆瓣轻小说标签热门图书")
        section(DOUBAN, POPULAR, novel, "畅销图书", timeliness = Time.CURRENT, note = "豆瓣畅销图书榜")
        section(DOUBAN, RATING, novel, "读书 Top250", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE)
        section(DOUBAN, GENRE, novel, "图书标签", genre, Time.CATALOG, note = "按豆瓣热度排序",
            options = doubanNovelGenres)

        section(DOUBAN, NEW_RELEASES, manga, "漫画最新", timeliness = Time.RECENT, note = "豆瓣漫画标签最新出版")
        section(DOUBAN, POPULAR, manga, "漫画热门", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE)
        section(DOUBAN, RATING, manga, "漫画高分", timeliness = Time.ALL_TIME, note = ALL_TIME_NOTE)
        section(DOUBAN, GENRE, manga, "漫画标签", genre, Time.CATALOG, note = "按豆瓣热度排序",
            options = doubanMangaGenres)
    }
}
