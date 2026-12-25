package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray

/** Searchable formats, not a promise of account, chart or progress support.
 * Local video sources do not reliably distinguish animation from live action.
 */
enum class TrackingCatalogType(val mediaKind: String) {
    MANGA("MANGA"), NOVEL("NOVEL"), ANIME("VIDEO"), FILM_TV("VIDEO"),
}

/** Account-list progress is narrower than the public catalog. */
fun supportsTrackerProgress(service: Int, kind: String): Boolean = when (service) {
    PublicTrackingSite.BANGUMI.id -> kind == "VIDEO"
    PublicTrackingSite.ANILIST.id, PublicTrackingSite.MAL.id, PublicTrackingSite.KITSU.id, PublicTrackingSite.SHIKIMORI.id ->
        kind in setOf("MANGA", "NOVEL", "VIDEO")
    else -> false
}

/** IDs match Android's persisted ScrobblerService IDs. No account or list writes are performed here. */
enum class PublicTrackingSite(
    val id: Int,
    val title: String,
    val pageSize: Int = 20,
    val supportsAccount: Boolean = true,
    val supportsCharts: Boolean = true,
) {
    SHIKIMORI(1, "Shikimori"), ANILIST(2, "AniList"), MAL(3, "MyAnimeList"),
    KITSU(4, "Kitsu"), BANGUMI(5, "Bangumi", 10), MANGAUPDATES(6, "MangaUpdates"), SIMKL(7, "SIMKL", 10),
    MANGABAKA(8, "MangaBaka"), TMDB(9, "TMDB"), DOUBAN(10, "豆瓣", supportsAccount = false),
    COMICK(11, "ComicK");

    /**
     * Whether a connected account keeps watched/read progress. TMDB accounts only hold a watchlist and ratings, so
     * progress edits and automatic progress sync do not apply there.
     */
    val supportsProgress: Boolean get() = supportsAccount && this !in setOf(TMDB, COMICK)

    fun supportsCharts(kind: String): Boolean = supportsCharts && supports(kind) && (this != COMICK || kind == "MANGA")

    fun supportsCalendar(kind: String): Boolean = kind == "VIDEO" && this in
        listOf(BANGUMI, ANILIST, SHIKIMORI, SIMKL)

    fun supportsBookTrends(kind: String): Boolean = this == ANILIST && kind in listOf("MANGA", "NOVEL")

    /** Dated single-volume releases; Bangumi's manga and novel categories are connected. */
    fun supportsBookReleases(kind: String): Boolean = this == BANGUMI && kind in listOf("MANGA", "NOVEL")

    // Bangumi's keyword adapter asks for books or animation. The live-action *chart* is separate.
    val catalogTypes: List<TrackingCatalogType> by lazy {
        when (this) {
            MANGAUPDATES, MANGABAKA -> listOf(TrackingCatalogType.MANGA, TrackingCatalogType.NOVEL)
            COMICK -> listOf(TrackingCatalogType.MANGA, TrackingCatalogType.ANIME)
            SIMKL, TMDB -> listOf(TrackingCatalogType.ANIME, TrackingCatalogType.FILM_TV)
            DOUBAN -> TrackingCatalogType.entries
            ANILIST, MAL, SHIKIMORI, KITSU, BANGUMI ->
                listOf(TrackingCatalogType.MANGA, TrackingCatalogType.NOVEL, TrackingCatalogType.ANIME)
        }
    }

    fun supports(kind: String): Boolean = catalogTypes.any { it.mediaKind == kind }
}

/** The platform supplies local day boundaries, including timezone and daylight-saving transitions. */
data class TrackingScheduleDay(val start: Long, val end: Long) {
    init { require(end > start && end - start <= 26 * 60 * 60) }
}

data class TrackingMetadata(
    val service: Int,
    val remoteId: Long,
    val title: String,
    val alternateTitles: List<String> = emptyList(),
    val coverUrl: String? = null,
    val description: String? = null,
    val score: Float? = null,
    val scoreMax: Float = 10f,
    val tags: List<String> = emptyList(),
    val authors: List<String> = emptyList(),
    val year: Int? = null,
    val totalChapters: Int? = null,
    val url: String,
    val mediaKind: String,
    val remoteType: String? = null,
    /** The site's calendar date of the release (yyyy-MM-dd, no time zone), when it states a complete one. */
    val releaseDate: String? = null,
    /** The series a single volume belongs to; null when unknown or the work stands alone. */
    val seriesId: Long? = null,
    /** Optional title logo / wordmark artwork URL (e.g. TMDB `images.logos`). */
    val logoUrl: String? = null,
    val titleVariants: Map<String, String> = emptyMap(),
    val rawHid: String? = null,
) {
    /** Source queries and match ranking must remain independent of the display preference. */
    val matchingTitles: List<String> get() = (listOf(title) + alternateTitles).distinct()
}

/**
 * One page of a catalog. [hasMore] comes from the size of the site's own page, before entries of another media kind
 * or without identity are dropped, so a filtered page (even an empty one) does not end the list early.
 */
data class TrackingPage(val items: List<TrackingMetadata>, val hasMore: Boolean) {
    internal fun filter(predicate: (TrackingMetadata) -> Boolean) = copy(items = items.filter(predicate))
}

/** Platform-independent discovery, parsing and media identity. The platform owns the HTTP engine. */
class PublicTrackingApi(
    private val client: HttpClient,
    clientIds: Map<Int, String> = emptyMap(),
    private val bangumiBaseUrl: String = BangumiDiscoveryApi.BASE_URL,
    titleLanguage: () -> String? = { null },
) {
    private val bangumi = BangumiDiscoveryApi(client)
    private val additional = AdditionalTrackingApi(client, clientIds)
    private val supplements = TrackingSupplementApi(client, clientIds, ::catalogItem, bangumiBaseUrl)
    private val entityProfiles = TrackingEntityProfileApi(client, ::catalogItem, bangumiBaseUrl)
    private val bangumiSections = BangumiSections(bangumi, bangumiBaseUrl) { json, kind -> bangumiItem(json, kind) }
    private val anilistSections = AniListSections(additional.http) { json, kind -> anilistItem(json, kind) }
    private val malSections = MalSections(additional.http, additional::mal)
    private val kitsuSections = KitsuSections(additional.http) { json, kind ->
        kitsuItem(json, if (kind == "VIDEO") "anime" else "manga", kind)
    }
    private val shikimoriSections = ShikimoriSections(additional.http, additional::shikimori)
    private val mangaUpdatesSections = MangaUpdatesSections(additional.http, additional::mangaUpdates)
    private val simklSections = SimklSections(additional.http, additional::simkl) { type, page ->
        additional.videos("", type, page)
    }
    private val tmdbSections = TmdbSections(client, clientIds, titleLanguage)
    private val doubanSections = DoubanSections(client)
    private val mangaBaka = MangaBakaCatalog(client)
    private val comick = ComicKCatalog(client)
    private val community = TrackingCommunityApi(client, ::catalogItem) { kind, page ->
        doubanSections.browse(kind, popular = true, page = page)
    }

    /** Whether [sectionPage] serves [sectionId] for the site and media kind ([TrackingSectionIds.supported]). */
    fun supportsSection(site: PublicTrackingSite, mediaKind: String, sectionId: String): Boolean =
        sectionId in TrackingSectionIds.supported(site, mediaKind)

    /**
     * One page of a site's native section. [TrackingPage.hasMore] follows the site's raw page, so a page emptied by
     * filtering (media kind, status, release date) does not end the list. Calendars need [TrackingQuery.day] and, for
     * Bangumi's weekly schedule, [TrackingQuery.weekday]; windows counted back from today need [TrackingQuery.date].
     */
    suspend fun sectionPage(site: PublicTrackingSite, mediaKind: String, query: TrackingQuery): TrackingPage {
        require(supportsSection(site, mediaKind, query.sectionId)) { "此网站不支持该栏目" }
        val id = query.sectionId
        return when {
            id == TrackingSectionIds.CALENDAR_MOVIES -> {
                val day = requireNotNull(query.day) { "缺少日期" }
                if (query.page > 1) return TrackingPage(emptyList(), hasMore = false)
                TrackingPage(additional.calendar(site, day, "movies", query.page).distinctBy { it.remoteId }, false)
            }
            TrackingSectionIds.isCalendar(id) -> return recommendationsPage(site, mediaKind, id,
                // Only Bangumi's schedule is per weekday; the others read the exact day boundaries.
                if (site == PublicTrackingSite.BANGUMI) query.weekday else query.weekday.coerceIn(1, 7),
                query.page, query.day)
            id == TrackingSectionIds.POPULAR || id == TrackingSectionIds.RATING ->
                browsePage(site, mediaKind, id == TrackingSectionIds.POPULAR, query.page)
            else -> when (site) {
                PublicTrackingSite.BANGUMI -> bangumiSections.page(mediaKind, query)
                PublicTrackingSite.ANILIST -> anilistSections.page(mediaKind, query)
                PublicTrackingSite.MAL -> malSections.page(mediaKind, query)
                PublicTrackingSite.KITSU -> kitsuSections.page(mediaKind, query)
                PublicTrackingSite.SHIKIMORI -> shikimoriSections.page(mediaKind, query)
                PublicTrackingSite.MANGAUPDATES -> mangaUpdatesSections.page(mediaKind, query)
                PublicTrackingSite.SIMKL -> simklSections.page(query)
                PublicTrackingSite.TMDB -> tmdbSections.page(query)
                PublicTrackingSite.DOUBAN -> doubanSections.page(mediaKind, query)
                PublicTrackingSite.MANGABAKA -> mangaBaka.browse(mediaKind, "trending_7d", query.page)
                PublicTrackingSite.COMICK -> comick.section(mediaKind, id, query.page)
            }
        }.valid(mediaKind).let { page -> page.copy(items = page.items.distinctBy { it.remoteId }) }
    }

    suspend fun recommendations(
        site: PublicTrackingSite,
        mediaKind: String,
        category: String,
        weekday: Int,
        page: Int,
        day: TrackingScheduleDay? = null,
    ): List<TrackingMetadata> = recommendationsPage(site, mediaKind, category, weekday, page, day).items

    /** Calendar is a finite, weekday-specific anime feed; it cannot be requested for a book space. */
    suspend fun recommendationsPage(
        site: PublicTrackingSite,
        mediaKind: String,
        category: String,
        weekday: Int,
        page: Int,
        day: TrackingScheduleDay? = null,
    ): TrackingPage {
        require(page > 0 && site.supports(mediaKind))
        if (category.startsWith("calendar")) {
            require(site.supportsCalendar(mediaKind) && weekday in 1..7)
            require(category == "calendar" || (site == PublicTrackingSite.SIMKL && category == "calendar_tv"))
            if (page > 1) return TrackingPage(emptyList(), hasMore = false)
            val items = when (site) {
                PublicTrackingSite.BANGUMI -> {
                    Json.parseToJsonElement(bangumi.calendar(bangumiBaseUrl)).jsonArray
                        .map { it.jsonObject }.filter { it.obj("weekday").int("id") == weekday }
                        .flatMap { it.array("items") }.map { it.jsonObject }.filter { it.int("type") == 2 }
                        .map { bangumiItem(it, "VIDEO") }
                }
                PublicTrackingSite.ANILIST -> anilistCalendar(requireNotNull(day))
                else -> additional.calendar(site, requireNotNull(day),
                    if (category == "calendar_tv") "tv" else "anime", page)
            }
            return TrackingPage(items.filter { it.remoteId > 0 && it.title.isNotBlank() && it.mediaKind == mediaKind }
                .distinctBy { it.remoteId }, hasMore = false)
        }
        require(category == "popular" || category == "rating")
        return browsePage(site, mediaKind, category == "popular", page).filter { it.mediaKind == mediaKind }
    }

    /** AniList counts related activity in the past hour. Zero activity is not evidence of a trend. */
    suspend fun bookTrends(site: PublicTrackingSite, kind: String): List<TrackingMetadata> {
        if (!site.supportsBookTrends(kind)) return emptyList()
        val format = anilistFormat(kind)
        return anilist("""query { Page(perPage: 20) {
            media(type: MANGA, isAdult: false, sort: TRENDING_DESC$format) {
                $ANILIST_SEARCH_FIELDS trending coverImage { extraLarge }
            } } }""").obj("Page").array("media")
            .map { it.jsonObject }
            .filter {
                val format = it.text("format")
                val matchesKind = if (kind == "NOVEL") format == "NOVEL" else format in listOf("MANGA", "ONE_SHOT")
                it.text("type") == "MANGA" && matchesKind && (it.int("trending") ?: 0) > 0
            }
            .map { anilistItem(it, kind) }
            .filter { it.remoteId > 0 && it.title.isNotBlank() && it.coverUrl != null }
            .distinctBy { it.remoteId }
    }

    /**
     * Bangumi's manga or novels released within [since]..[today] (both yyyy-MM-dd), newest first, at most [limit], each
     * with the series it belongs to. One search request ranked by collections, so a busy window keeps its most
     * collected works; undated, adult and coverless entries are left out. [onPartial] receives them before their
     * series are looked up, and a work whose series cannot be read keeps a null [TrackingMetadata.seriesId].
     */
    suspend fun bookReleases(
        site: PublicTrackingSite,
        mediaKind: String,
        since: String,
        today: String,
        limit: Int = BOOK_RELEASE_LIMIT,
        onPartial: (suspend (List<TrackingMetadata>) -> Unit)? = null,
    ): List<TrackingMetadata> {
        if (!site.supportsBookReleases(mediaKind) || limit <= 0) return emptyList()
        require(isCalendarDate(since) && isCalendarDate(today) && since <= today) { "无效的发售日期范围" }
        val releases = bangumiSections.recentReleases(mediaKind, since, today)
            .filter { it.remoteId > 0 && it.title.isNotBlank() && it.coverUrl != null && it.mediaKind == mediaKind }
            .distinctBy { it.remoteId }
            .take(limit)
        // The volumes show at once; their series (one request each) follow.
        onPartial?.invoke(releases)
        return releases.chunked(SERIES_LOOKUPS).flatMap { batch ->
            coroutineScope {
                batch.map { async { it.copy(seriesId = bangumiSeries(it.remoteId)) } }.awaitAll()
            }
        }
    }

    private suspend fun bangumiSeries(id: Long): Long? = try {
        Json.parseToJsonElement(bangumi.relatedSubjects(id, bangumiBaseUrl)).jsonArray
            .map { it.jsonObject }
            .firstOrNull { it.text("relation") == "系列" && it.int("type") == 1 }
            ?.long("id")?.takeIf { it > 0 }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun anilistCalendar(day: TrackingScheduleDay): List<TrackingMetadata> {
        val result = ArrayList<TrackingMetadata>()
        var page = 1
        do {
            check(page <= 100) { "AniList 排期分页超出范围" }
            val data = anilist("""query { Page(page: $page, perPage: 50) {
                pageInfo { hasNextPage }
                airingSchedules(airingAt_greater: ${day.start - 1}, airingAt_lesser: ${day.end},
                sort: TIME) { airingAt media { $ANILIST_SEARCH_FIELDS coverImage { extraLarge } } } } }""").obj("Page")
            result += data.array("airingSchedules").map { it.jsonObject }
                .filter { (it.long("airingAt") ?: Long.MIN_VALUE) in day.start until day.end }
                .map { anilistItem(it.obj("media"), "VIDEO") }
            page++
        } while (data.obj("pageInfo").text("hasNextPage") == "true")
        return result
    }

    suspend fun supplement(
        site: PublicTrackingSite,
        id: Long,
        kind: String,
        remoteType: String? = null,
    ): TrackingSupplement {
        require(id > 0 && site.supports(kind))
        return when (site) {
            PublicTrackingSite.TMDB -> tmdbSections.supplement(id)
            PublicTrackingSite.DOUBAN -> doubanSections.supplement(id, kind, remoteType)
            else -> supplements.load(site, id, kind)
        }
    }

    /** Optional person data does not block or replace the work's metadata, reviews, or episode list. */
    suspend fun entityRails(site: PublicTrackingSite, id: Long, kind: String): TrackingSupplement {
        require(id > 0 && site.supports(kind))
        val rails = entityProfiles.rails(site, id, kind)
        return TrackingSupplement(characters = rails.characters, staff = rails.staff)
    }

    suspend fun entityProfile(site: PublicTrackingSite, kind: TrackingEntityKind, id: Long): TrackingEntityProfile? =
        if (site == PublicTrackingSite.TMDB && kind == TrackingEntityKind.PERSON) {
            require(id > 0)
            if (id > Int.MAX_VALUE) null else tmdbSections.personProfile(id.toInt())
        } else {
            entityProfiles.load(site, kind, id)
        }

    fun supportsCommunity(site: PublicTrackingSite, mediaKind: String): Boolean =
        community.supports(site, mediaKind)

    suspend fun communityFeed(
        site: PublicTrackingSite,
        mediaKind: String,
        kind: String = TrackingCommunityKinds.REVIEW,
        page: Int = 1,
    ): TrackingCommunityPage = community.feed(site, mediaKind, kind, page)

    internal fun catalogItem(site: PublicTrackingSite, json: JsonObject, kind: String): TrackingMetadata = when (site) {
        PublicTrackingSite.BANGUMI -> bangumiItem(json, kind)
        PublicTrackingSite.ANILIST -> anilistItem(json, kind)
        PublicTrackingSite.KITSU -> kitsuItem(json, if (kind == "VIDEO") "anime" else "manga", kind)
        else -> additional.catalogItem(site, json, kind)
    }

    /** A TMDB movie (`isTv = false`) or show row, with the shared movie/TV identity encoding; null without identity. */
    internal fun tmdbItem(json: JsonObject, isTv: Boolean): TrackingMetadata? = tmdbSections.toMetadata(json, isTv)

    suspend fun search(
        site: PublicTrackingSite,
        query: String,
        mediaKind: String,
        page: Int = 1,
    ): List<TrackingMetadata> = searchPage(site, query, mediaKind, page).items

    suspend fun searchPage(
        site: PublicTrackingSite,
        query: String,
        mediaKind: String,
        page: Int = 1,
    ): TrackingPage {
        require(page > 0)
        require(site.supports(mediaKind)) { "此网站不支持该作品类型" }
        val text = query.trim()
        if (text.isEmpty()) return TrackingPage(emptyList(), hasMore = false)
        val anime = mediaKind == "VIDEO"
        return when (site) {
            PublicTrackingSite.BANGUMI -> sitePage(site,
                parse(bangumi.search(text, (page - 1) * site.pageSize, anime, bangumiBaseUrl)).array("data"),
            ) { subject ->
                // Both searches use subject type 1 (book). Keep unclassified books available for review.
                val kind = when (subject.text("platform")) {
                    "漫画", "漫畫" -> "MANGA"
                    "小说", "小說", "轻小说", "輕小說" -> "NOVEL"
                    else -> mediaKind
                }
                bangumiItem(subject, kind, fullCover = false)
            }
            PublicTrackingSite.ANILIST -> {
                val format = anilistFormat(mediaKind)
                val data = anilist("""query { Page(page: $page, perPage: 20) {
                    media(type: ${if (anime) "ANIME" else "MANGA"}, search: ${JsonPrimitive(text)},
                    sort: SEARCH_MATCH$format) { $ANILIST_SEARCH_FIELDS } } }""")
                sitePage(site, data.obj("Page").array("media")) { anilistItem(it, mediaKind, fullCover = false) }
            }
            PublicTrackingSite.KITSU -> {
                val type = if (anime) "anime" else "manga"
                val data = client.prepareGet("https://kitsu.io/api/edge/$type") {
                    expectSuccess = true
                    url.parameters.append("filter[text]", text)
                    if (mediaKind == "NOVEL") url.parameters.append("filter[subtype]", "novel")
                    url.parameters.append("page[limit]", "20")
                    url.parameters.append("page[offset]", ((page - 1) * 20).toString())
                }.execute { parse(it.bodyAsText()) }
                sitePage(site, data.array("data")) { kitsuItem(it, type, mediaKind, fullCover = false) }
            }
            PublicTrackingSite.TMDB -> tmdbSections.search(text, page)
            PublicTrackingSite.DOUBAN -> doubanSections.search(text, mediaKind, page)
            PublicTrackingSite.MANGABAKA -> mangaBaka.search(text, mediaKind, page)
            PublicTrackingSite.COMICK -> comick.search(text, mediaKind, page)
            else -> additional.search(site, text, mediaKind, page)
        }.filter { it.remoteId > 0 && it.title.isNotBlank() && it.mediaKind == mediaKind }
    }

    /** Resolve a provider-owned slug by exact match without requesting the caller's URL. */
    suspend fun kitsuIdForSlug(slug: String, mediaKind: String): Long? {
        require(slug.matches(Regex("[A-Za-z0-9_-]{1,160}")))
        val type = if (mediaKind == "VIDEO") "anime" else "manga"
        val result = client.prepareGet("https://kitsu.app/api/edge/$type") {
            expectSuccess = true
            url.parameters.append("filter[slug]", slug)
        }.execute { parse(it.bodyAsText()) }
        val row = result.array("data").singleOrNull() as? JsonObject ?: return null
        return row.long("id")?.takeIf { it in 1L..Int.MAX_VALUE.toLong() &&
            row.text("type") == type && row.obj("attributes").text("slug") == slug }
    }

    suspend fun comickDetails(id: Long): TrackingMetadata = comick.details(id)

    suspend fun details(site: PublicTrackingSite, id: Long, mediaKind: String, remoteType: String = "anime"): TrackingMetadata {
        require(id > 0)
        require(site.supports(mediaKind)) { "此网站不支持该作品类型" }
        val item = when (site) {
            PublicTrackingSite.BANGUMI -> bangumiItem(parse(bangumi.details(id, bangumiBaseUrl)), mediaKind)
            PublicTrackingSite.ANILIST -> anilistItem(anilist("query { Media(id: $id) { $ANILIST_FIELDS } }")
                .obj("Media"), mediaKind)
            PublicTrackingSite.KITSU -> {
                val type = if (mediaKind == "VIDEO") "anime" else "manga"
                val data = client.prepareGet("https://kitsu.io/api/edge/$type/$id") {
                    expectSuccess = true
                    url.parameters.append("include", "categories")
                }.execute { parse(it.bodyAsText()) }
                kitsuItem(data.obj("data"), type, mediaKind).copy(tags = data.array("included").mapNotNull {
                    it.jsonObject.takeIf { item -> item.text("type") == "categories" }?.obj("attributes")?.text("title")
                })
            }
            PublicTrackingSite.TMDB -> tmdbSections.details(id)
            PublicTrackingSite.DOUBAN -> doubanSections.details(id, mediaKind, remoteType)
            PublicTrackingSite.MANGABAKA -> mangaBaka.details(id, mediaKind)
            PublicTrackingSite.COMICK -> comick.details(id, mediaKind)
            else -> additional.details(site, id, mediaKind, remoteType)
        }
        require(item.remoteId == id && item.title.isNotBlank()) { "追踪网站返回了无效的作品详情" }
        return item
    }

    suspend fun videos(query: String, remoteType: String, page: Int): List<TrackingMetadata> =
        videosPage(query, remoteType, page).items

    suspend fun videosPage(query: String, remoteType: String, page: Int): TrackingPage =
        additional.videos(query, remoteType, page)

    suspend fun browse(site: PublicTrackingSite, mediaKind: String, popular: Boolean, page: Int): List<TrackingMetadata> =
        browsePage(site, mediaKind, popular, page).items

    suspend fun browsePage(site: PublicTrackingSite, mediaKind: String, popular: Boolean, page: Int): TrackingPage {
        require(page > 0 && site.supports(mediaKind))
        val anime = mediaKind == "VIDEO"
        return when (site) {
            PublicTrackingSite.BANGUMI -> {
                val data = client.preparePost("${bangumiBaseUrl.trimEnd('/')}/v0/search/subjects") {
                    expectSuccess = true
                    url.parameters.append("limit", "10")
                    url.parameters.append("offset", ((page - 1) * 10).toString())
                    header("Content-Type", "application/json")
                    setBody(JsonObject(mapOf("keyword" to JsonPrimitive(""),
                        "sort" to JsonPrimitive(if (popular) "heat" else "rank"),
                        "filter" to JsonObject(buildMap {
                            put("type", JsonArray(listOf(JsonPrimitive(if (anime) 2 else 1))))
                            // Bangumi's book type includes both manga and novels; constrain recommendations by tag.
                            if (!anime) put("tag", JsonArray(listOf(JsonPrimitive(
                                if (mediaKind == "NOVEL") "小说" else "漫画"))))
                        }),
                    )).toString())
                }.execute { parse(it.bodyAsText()) }
                sitePage(site, data.array("data")) { bangumiItem(it, mediaKind, false) }
            }
            PublicTrackingSite.ANILIST -> {
                val format = anilistFormat(mediaKind)
                val data = anilist("""query { Page(page: $page, perPage: 20) {
                    media(type: ${if (anime) "ANIME" else "MANGA"},
                    sort: ${if (popular) "POPULARITY_DESC" else "SCORE_DESC"}$format) { $ANILIST_SEARCH_FIELDS } } }""")
                sitePage(site, data.obj("Page").array("media")) { anilistItem(it, mediaKind, false) }
            }
            PublicTrackingSite.KITSU -> {
                val type = if (anime) "anime" else "manga"
                val data = client.prepareGet("https://kitsu.io/api/edge/$type") {
                    expectSuccess = true
                    url.parameters.append("sort", if (popular) "popularityRank" else "ratingRank")
                    if (mediaKind == "NOVEL") url.parameters.append("filter[subtype]", "novel")
                    url.parameters.append("page[limit]", "20")
                    url.parameters.append("page[offset]", ((page - 1) * 20).toString())
                }.execute { parse(it.bodyAsText()) }
                sitePage(site, data.array("data")) { kitsuItem(it, type, mediaKind, false) }
            }
            PublicTrackingSite.TMDB -> tmdbSections.browse(popular, page)
            PublicTrackingSite.DOUBAN -> doubanSections.browse(mediaKind, popular, page)
            PublicTrackingSite.MANGABAKA -> mangaBaka.browse(mediaKind, if (popular) "popularity_asc" else "score_desc", page)
            PublicTrackingSite.COMICK -> if (popular && mediaKind == "MANGA") comick.section(mediaKind, TrackingSectionIds.POPULAR, page) else TrackingPage(emptyList(), false)
            else -> additional.browse(site, mediaKind, popular, page)
        }.filter { it.remoteId > 0 && it.title.isNotBlank() }
    }

    private fun sitePage(site: PublicTrackingSite, rows: JsonArray, item: (JsonObject) -> TrackingMetadata) =
        TrackingPage(rows.map { item(it.jsonObject) }, hasMore = rows.size >= site.pageSize)

    private fun anilistFormat(kind: String): String = when (kind) {
        "NOVEL" -> ", format: NOVEL"
        "MANGA" -> ", format_in: [MANGA, ONE_SHOT]"
        else -> ""
    }

    private suspend fun anilist(query: String): JsonObject = additional.http.anilist(query)

    private fun bangumiItem(json: JsonObject, kind: String, fullCover: Boolean = true): TrackingMetadata {
        val id = json.long("id") ?: 0
        val original = json.text("name")
        val images = json.obj("images")
        val info = json.array("infobox").mapNotNull { entry ->
            val obj = entry.jsonObject
            if (obj.text("key") !in listOf("作者", "原作", "导演")) null else obj["value"]
        }.flatMap { value -> when (value) {
            is JsonPrimitive -> listOfNotNull(value.contentOrNull)
            is JsonArray -> value.mapNotNull { (it as? JsonObject)?.text("v") }
            else -> emptyList()
        } }
        return TrackingMetadata(5, id, json.text("name_cn") ?: original.orEmpty(), listOfNotNull(original),
            ((if (fullCover) images.text("large") else images.text("medium"))
                ?: images.text("common") ?: images.text("large") ?: images.text("medium"))
                ?.let { if (it.startsWith("http://lain.bgm.tv/")) "https://" + it.removePrefix("http://") else it },
            cleanTrackingDescription(json.text("summary")), json.obj("rating").float("score"),
            tags = json.array("tags").mapNotNull { it.jsonObject.text("name") }, authors = info.distinct(),
            year = json.text("date")?.take(4)?.toIntOrNull(), totalChapters = json.int("eps")?.takeIf { it > 0 },
            url = "https://bgm.tv/subject/$id", mediaKind = if (json.int("type") == 2) "VIDEO" else kind,
            releaseDate = json.text("date")?.takeIf(::isCalendarDate), titleVariants = trackerTitleVariants(5, json))
    }

    private fun anilistItem(json: JsonObject, kind: String, fullCover: Boolean = true): TrackingMetadata {
        val title = json.obj("title")
        val cover = json.obj("coverImage")
        val startDate = json.obj("startDate")
        val releaseDate = formatFuzzyDate(startDate.int("year"), startDate.int("month"), startDate.int("day"))
        return TrackingMetadata(2, json.long("id") ?: 0,
            title.text("userPreferred") ?: title.text("romaji") ?: title.text("native").orEmpty(),
            listOfNotNull(title.text("native"), title.text("english")),
            (if (fullCover) cover.text("extraLarge") else cover.text("medium")) ?: cover.text("large"),
            cleanTrackingDescription(json.text("description")), json.float("meanScore"), 100f,
            json.array("genres").mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
            json.obj("staff").array("edges").mapNotNull { edge -> edge.jsonObject.takeIf {
                val role = it.text("role").orEmpty()
                role.contains("Story") || role.contains("Art") || role == "Original Creator" || role == "Director"
            }?.obj("node")?.obj("name")?.text("full") }.distinct(),
            startDate.int("year"), json.int(if (kind == "VIDEO") "episodes" else "chapters"),
            json.text("siteUrl")
                ?: "https://anilist.co/${if (kind == "VIDEO") "anime" else "manga"}/${json.long("id")}",
            when {
                json.text("type") == "ANIME" -> "VIDEO"
                json.text("format") == "NOVEL" -> "NOVEL"
                else -> "MANGA"
            },
            releaseDate = releaseDate, titleVariants = trackerTitleVariants(2, json))
    }

    private fun formatFuzzyDate(year: Int?, month: Int?, day: Int?): String? {
        if (year == null || month == null || day == null) return null
        val value = "${year.toString().padStart(4, '0')}-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"
        return value.takeIf { TrackingDates.isDate(it) }
    }

    private fun kitsuItem(json: JsonObject, type: String, kind: String, fullCover: Boolean = true): TrackingMetadata {
        val attrs = json.obj("attributes")
        val titles = attrs.obj("titles")
        val cover = attrs.obj("posterImage")
        val id = json.long("id") ?: 0
        return TrackingMetadata(4, id, attrs.text("canonicalTitle") ?: titles.text("en_jp").orEmpty(),
            titles.values.mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
            (if (fullCover) cover.text("original") else cover.text("medium"))
                ?: cover.text("large") ?: cover.text("medium"), cleanTrackingDescription(attrs.text("synopsis")),
            attrs.float("averageRating"), 100f, year = attrs.text("startDate")?.take(4)?.toIntOrNull(),
            totalChapters = attrs.int(if (type == "anime") "episodeCount" else "chapterCount"),
            titleVariants = trackerTitleVariants(4, json),
            url = "https://kitsu.io/$type/${attrs.text("slug") ?: id}",
            mediaKind = when {
                type == "anime" -> "VIDEO"
                attrs.text("subtype") == "novel" -> "NOVEL"
                attrs.text("subtype") != null -> "MANGA"
                else -> kind
            })
    }

    private fun isCalendarDate(value: String) = CALENDAR_DATE.matches(value)
    private fun parse(text: String) = Json.parseToJsonElement(text).jsonObject
    private fun JsonObject.obj(key: String) = this[key] as? JsonObject ?: JsonObject(emptyMap())
    private fun JsonObject.array(key: String) = this[key] as? JsonArray ?: JsonArray(emptyList())
    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun JsonObject.long(key: String) = text(key)?.toLongOrNull()
    private fun JsonObject.int(key: String) = text(key)?.toIntOrNull()
    private fun JsonObject.float(key: String) = text(key)?.toFloatOrNull()?.takeIf { it.isFinite() && it > 0 }

    companion object {
        /** Newest volumes whose series are looked up; enough to fill the lead even on a bulk release day. */
        const val BOOK_RELEASE_LIMIT = 24
        private const val BOOK_RELEASE_PAGE = 50
        private const val SERIES_LOOKUPS = 4
        private val CALENDAR_DATE = Regex("[1-9]\\d{3}-(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])")

        private const val ANILIST_SEARCH_FIELDS = """id type format title { userPreferred romaji native english }
            coverImage { medium large } siteUrl meanScore"""
        private const val ANILIST_FIELDS = """id type format title { userPreferred romaji native english }
            coverImage { extraLarge large } description(asHtml: false) siteUrl meanScore genres
            startDate { year } episodes chapters staff(perPage: 25) { edges { role node { name { full } } } }"""
    }
}
