package org.skepsun.kototoro.ios

import org.skepsun.kototoro.core.ui.markdown.MarkdownBlock
import org.skepsun.kototoro.core.ui.markdown.parseMarkdownBlocks
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.engine.ProxyBuilder
import io.ktor.http.Url
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.header
import io.ktor.client.plugins.defaultRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.native.Platform
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSUserDefaults
import org.skepsun.kototoro.core.db.entity.TrackingSiteItemEntity
import org.skepsun.kototoro.core.library.CatalogueFavourite
import org.skepsun.kototoro.core.library.FavouriteCatalogBatch
import org.skepsun.kototoro.core.library.FavouriteCandidate
import org.skepsun.kototoro.core.library.FavouriteCatalogueReview
import org.skepsun.kototoro.core.library.SourceTracking
import org.skepsun.kototoro.core.library.encodeTrackingStrings
import org.skepsun.kototoro.core.library.decodeTrackingStrings
import org.skepsun.kototoro.explore.home.BrowseHomeRules
import org.skepsun.kototoro.tracking.discovery.PublicTrackingApi
import org.skepsun.kototoro.tracking.discovery.PublicTrackingSite
import org.skepsun.kototoro.tracking.discovery.TrackingArticleBody
import org.skepsun.kototoro.tracking.discovery.TrackingArticleFormat
import org.skepsun.kototoro.tracking.discovery.TrackingCommentReply
import org.skepsun.kototoro.tracking.discovery.TrackingCommentThread
import org.skepsun.kototoro.tracking.discovery.TrackingCommunityPage
import org.skepsun.kototoro.tracking.discovery.TrackingCommunityPost
import org.skepsun.kototoro.tracking.discovery.TrackingEpisode
import org.skepsun.kototoro.tracking.discovery.TrackingMetadata
import org.skepsun.kototoro.tracking.discovery.TrackingPage
import org.skepsun.kototoro.tracking.discovery.TrackingSectionIds
import org.skepsun.kototoro.tracking.discovery.TrackingEntityExternalWork
import org.skepsun.kototoro.tracking.discovery.TrackingEntityKind
import org.skepsun.kototoro.tracking.discovery.TrackingEntityProfile
import org.skepsun.kototoro.tracking.discovery.TrackingPerson
import org.skepsun.kototoro.tracking.discovery.TrackingRelated
import org.skepsun.kototoro.tracking.discovery.TrackingReview
import org.skepsun.kototoro.tracking.discovery.TrackingSupplement
import org.skepsun.kototoro.tracking.discovery.TrackingScheduleDay
import org.skepsun.kototoro.tracking.discovery.TrackingQuery
import org.skepsun.kototoro.tracking.discovery.TrackingSeason
import org.skepsun.kototoro.tracking.domain.TrackingDiscoveryCatalog
import org.skepsun.kototoro.tracking.domain.TrackingDiscoverySection
import org.skepsun.kototoro.tracking.discovery.mangaUpdatesArticleMarkdown
import org.skepsun.kototoro.tracking.discovery.shikimoriArticleMarkdown

interface IosFavouriteSearchListener {
    fun onProgress(completed: Int, total: Int, matched: Int, failed: Int)
}

class IosFavouriteMatch internal constructor(candidate: FavouriteCandidate, val viaSiteLink: Boolean = false) {
    val key = candidate.key
    val workKey = candidate.work.id.toString()
    val siteTitle = trackingSiteTitle(candidate.item.service)
    val title = candidate.work.title
    val source = candidate.work.source
    val remoteTitle = iosDisplayTrackerTitle(candidate.item.title,
        org.skepsun.kototoro.tracking.domain.decodeTrackerTitles(candidate.item.titleVariantsJson))
    val remoteId = candidate.item.remoteHid ?: candidate.item.remoteId.toString()
}

class IosFavouriteSitePage internal constructor(val service: Int, val searched: Int, val failed: Int, val remaining: Int) {
    val title = trackingSiteTitle(service)
}

class IosFavouriteReview internal constructor(internal val value: FavouriteCatalogueReview) {
    val matches = value.matches.map { IosFavouriteMatch(it) }
    val sites = value.sites.map { (service, page) ->
        IosFavouriteSitePage(service, page.searched, page.failed, page.remaining.size)
    }

    fun without(keys: List<String>) = IosFavouriteReview(value.without(keys.toSet()))
}

class IosTrackingSite internal constructor(private val value: PublicTrackingSite) {
    val id: Int get() = value.id
    val title: String get() = value.title
    val pageSize: Int get() = value.pageSize
    val supportsAccount: Boolean get() = value.supportsAccount
    val supportsCharts: Boolean get() = value.supportsCharts
    /** Automatic integer-progress sync is deliberately unavailable on ComicK; its manual editor is lossless. */
    val supportsProgress: Boolean get() = value.supportsProgress && value != PublicTrackingSite.COMICK
    val supportsManualProgress: Boolean get() = supportsProgress || value == PublicTrackingSite.COMICK
    val supportsNotes: Boolean get() = value.supportsAccount && id !in listOf(6, 7, 9, PublicTrackingSite.COMICK.id)
    val catalogTypes: List<String> = value.catalogTypes.map { it.name }
    fun supports(mediaKind: String): Boolean = value.supports(mediaKind)
    /** Searchable media kinds may exceed the site's public discovery feeds (ComicK anime, for example). */
    fun supportsDiscovery(mediaKind: String): Boolean =
        value.supportsCharts(mediaKind) && TrackingDiscoveryCatalog.sections(value.id, mediaKind).isNotEmpty()
}

data class IosTrackingSection(val id: String, val title: String)

class IosTrackingSectionOption internal constructor(val value: String, val title: String)

/**
 * A tracking site's native discovery section (`core-domain` [TrackingDiscoverySection]). [parameter] is `NONE`, `DATE`,
 * `SEASON`, `GENRE`, `STATUS` or `FORMAT`; [timeliness] is `DAILY`, `HOURLY`, `RECENT`, `SITE_TRENDING`, `CURRENT`,
 * `UPCOMING`, `CATALOG` or `ALL_TIME`. [title], [note] and option titles are localized; [note] says what the section
 * actually ranks whenever the title could overstate it, and should be shown with it.
 */
class IosTrackingDiscoverySection internal constructor(internal val value: TrackingDiscoverySection) {
    val id: String get() = value.sectionId
    val service: Int get() = value.site
    val title: String get() = localized(value.title)
    val note: String? get() = value.note?.let { localized(it) }
    val parameter: String get() = value.parameter.name
    val timeliness: String get() = value.timeliness.name
    val paged: Boolean get() = value.paged
    /** `anime`, `tv` or `movies` on SIMKL, for its details requests; null elsewhere. */
    val simklType: String? get() = value.simklType
    /** TMDB's catalog mode (`live` or `anime`); null elsewhere. */
    val tmdbMode: String? get() = value.tmdbMode
    val isSchedule: Boolean get() = value.isSchedule
    val isAllTime: Boolean get() = value.isAllTime
    val canLeadHero: Boolean get() = value.canLeadHero
    /** False when the reader must pick an option (genre, status, format) or a past season first. */
    val loadsByDefault: Boolean get() = value.loadsByDefault
    val options: List<IosTrackingSectionOption> get() = value.options.map {
        IosTrackingSectionOption(it.value, localized(it.title))
    }
}

/**
 * One request of a section. [date] is the device's local date (yyyy-MM-dd); calendars also need the local day's
 * [dayStart]/[dayEnd] (epoch seconds, 0 when unused) and Bangumi's its ISO [weekday]. [season] is `2026-fall`;
 * without it a season section uses the season of [date] (the next one for `next_season`). [genre], [status] and
 * [format] take an option value of the section.
 */
class IosTrackingQuery(
    val sectionId: String,
    val page: Int,
    val date: String?,
    val dayStart: Long,
    val dayEnd: Long,
    val weekday: Int,
    val season: String?,
    val genre: String?,
    val status: String?,
    val format: String?,
) {
    internal fun toQuery() = TrackingQuery(
        sectionId = sectionId,
        page = page,
        date = date?.takeIf(String::isNotBlank),
        day = if (dayEnd > dayStart && dayStart > 0) TrackingScheduleDay(dayStart, dayEnd) else null,
        weekday = weekday,
        season = season?.let { requireNotNull(TrackingSeason.parse(it)) { "无效的季度" } },
        genre = genre?.takeIf(String::isNotBlank),
        status = status?.takeIf(String::isNotBlank),
        format = format?.takeIf(String::isNotBlank),
    )
}

/** Pure discovery rules and season arithmetic for Swift; no network. */
object IosTrackingDiscovery {
    /** The site's native sections for the kind in display order; empty when the site does not cover the kind. */
    fun sections(service: Int, mediaKind: String): List<IosTrackingDiscoverySection> =
        TrackingDiscoveryCatalog.sections(service, mediaKind).map(::IosTrackingDiscoverySection)

    fun section(service: Int, mediaKind: String, sectionId: String): IosTrackingDiscoverySection? =
        TrackingDiscoveryCatalog.section(service, mediaKind, sectionId)?.let(::IosTrackingDiscoverySection)

    /** `2026-fall` for a date (yyyy-MM-dd) in October to December 2026. */
    fun season(date: String): String = TrackingSeason.of(date).toString()

    fun nextSeason(season: String): String = parse(season).next().toString()

    fun previousSeason(season: String): String = parse(season).previous().toString()

    fun seasonYear(season: String): Int = parse(season).year

    /** `WINTER`, `SPRING`, `SUMMER` or `FALL`. */
    fun seasonName(season: String): String = parse(season).season.name

    /** Localized label such as "2026 秋季". */
    fun seasonTitle(season: String): String {
        val value = parse(season)
        val name = when (value.season) {
            TrackingSeason.Season.WINTER -> localized("冬季")
            TrackingSeason.Season.SPRING -> localized("春季")
            TrackingSeason.Season.SUMMER -> localized("夏季")
            TrackingSeason.Season.FALL -> localized("秋季")
        }
        return "${value.year} $name"
    }

    private fun parse(season: String) = requireNotNull(TrackingSeason.parse(season)) { "无效的季度" }

    private const val CACHE_SCHEMA_VERSION = 1

    private val cacheJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    /** Lossless JSON encoding of [IosTrackingItem] lists for on-disk discovery caches. */
    fun encodeItems(items: List<IosTrackingItem>): String =
        cacheJson.encodeToString(CachedTrackingItems(items = items.map(IosTrackingItem::toCached)))

    /** Decodes a list encoded by [encodeItems]; returns null on malformed, unsupported or corrupt JSON. */
    fun decodeItems(json: String): List<IosTrackingItem>? =
        runCatching { cacheJson.decodeFromString<CachedTrackingItems>(json) }
            .getOrNull()
            ?.takeIf { it.version == CACHE_SCHEMA_VERSION }
            ?.items
            ?.map(CachedTrackingItem::toIosItem)

    /** Lossless JSON encoding of an [IosTrackingPage] (items + hasMore). */
    fun encodePage(page: IosTrackingPage): String = encodePage(page.items, page.hasMore)

    /** Lossless JSON encoding of a discovery page's [items] and [hasMore] flag. */
    fun encodePage(items: List<IosTrackingItem>, hasMore: Boolean): String =
        cacheJson.encodeToString(CachedTrackingPage(items = items.map(IosTrackingItem::toCached), hasMore = hasMore))

    /** Decodes a page encoded by [encodePage]; returns null on malformed, unsupported or corrupt JSON. */
    fun decodePage(json: String): IosTrackingPage? =
        runCatching { cacheJson.decodeFromString<CachedTrackingPage>(json) }
            .getOrNull()
            ?.takeIf { it.version == CACHE_SCHEMA_VERSION }
            ?.let { page ->
                IosTrackingPage(
                    items = page.items.map(CachedTrackingItem::toIosItem),
                    hasMore = page.hasMore,
                )
            }
}

internal fun iosTrackerAppLanguage(): String = platform.Foundation.NSBundle.mainBundle.preferredLocalizations.firstOrNull() as? String ?: ""

internal fun iosTrackerRequestLanguage(): String? = org.skepsun.kototoro.tracking.domain.trackerRequestLanguage(
    NSUserDefaults.standardUserDefaults.stringForKey("tracker_title_language"), iosTrackerAppLanguage())

internal fun iosDisplayTrackerTitle(title: String, variants: Map<String, String>): String =
    org.skepsun.kototoro.tracking.domain.trackingDisplayTitle(title, variants,
        platform.Foundation.NSUserDefaults.standardUserDefaults.stringForKey("tracker_title_language"),
        iosTrackerAppLanguage())

class IosTrackingItem internal constructor(
    internal val value: TrackingMetadata,
    internal val detailed: Boolean = false,
) {
    val key: String get() = "${value.service}:${value.remoteId}"
    val service: Int get() = value.service
    val remoteId: String get() = value.remoteId.toString()
    val remoteHid: String? get() = value.rawHid
    val siteTitle: String get() = trackingSiteTitle(service)
    val title: String get() = iosDisplayTrackerTitle(value.title, value.titleVariants)
    val canonicalTitle: String get() = value.title
    val matchingTitles: List<String> get() = value.matchingTitles
    val alternateTitles: List<String> get() = value.alternateTitles.filter { it != title }.distinct()
    val coverUrl: String? get() = value.coverUrl
    val summary: String? get() = value.description
    val authors: List<String> get() = value.authors
    val tags: List<String> get() = value.tags
    val year: Int? get() = value.year
    val score: Float? get() = value.score
    val scoreMax: Float get() = value.scoreMax
    val url: String get() = value.url
    val mediaKind: String get() = value.mediaKind
    val totalChapters: Int? get() = value.totalChapters
    val remoteType: String? get() = value.remoteType
    /** yyyy-MM-dd, when the site dates the release. */
    val releaseDate: String? get() = value.releaseDate
    val seriesId: String? get() = value.seriesId?.toString()
    val logoUrl: String? get() = value.logoUrl
}

/** One page of a catalog; [hasMore] reflects the site's page, not the number of [items] left after filtering. */
class IosTrackingPage internal constructor(
    val items: List<IosTrackingItem>,
    val hasMore: Boolean,
) {
    internal constructor(value: TrackingPage) : this(value.items.map(::IosTrackingItem), value.hasMore)
}

@Serializable
private data class CachedTrackingItem(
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
    val url: String = "",
    val mediaKind: String,
    val remoteType: String? = null,
    val releaseDate: String? = null,
    val seriesId: Long? = null,
    val logoUrl: String? = null,
    val detailed: Boolean = false,
    val titleVariants: Map<String, String> = emptyMap(),
    val rawHid: String? = null,
)

@Serializable
private data class CachedTrackingItems(
    val version: Int = 1,
    val items: List<CachedTrackingItem>,
)

@Serializable
private data class CachedTrackingPage(
    val version: Int = 1,
    val items: List<CachedTrackingItem>,
    val hasMore: Boolean,
)

private fun IosTrackingItem.toCached() = CachedTrackingItem(
    service = value.service,
    remoteId = value.remoteId,
    title = value.title,
    alternateTitles = value.alternateTitles,
    coverUrl = value.coverUrl,
    description = value.description,
    score = value.score?.takeIf(Float::isFinite),
    scoreMax = value.scoreMax.takeIf(Float::isFinite) ?: 10f,
    tags = value.tags,
    authors = value.authors,
    year = value.year,
    totalChapters = value.totalChapters,
    url = value.url,
    mediaKind = value.mediaKind,
    remoteType = value.remoteType,
    releaseDate = value.releaseDate,
    seriesId = value.seriesId,
    logoUrl = value.logoUrl,
    detailed = detailed,
    titleVariants = value.titleVariants,
    rawHid = value.rawHid,
)

private fun CachedTrackingItem.toIosItem() = IosTrackingItem(
    value = TrackingMetadata(
        service = service,
        remoteId = remoteId,
        title = title,
        alternateTitles = alternateTitles,
        coverUrl = coverUrl,
        description = description,
        score = score?.takeIf(Float::isFinite),
        scoreMax = scoreMax.takeIf(Float::isFinite) ?: 10f,
        tags = tags,
        authors = authors,
        year = year,
        totalChapters = totalChapters,
        url = url,
        mediaKind = mediaKind,
        remoteType = remoteType,
        releaseDate = releaseDate,
        seriesId = seriesId,
        logoUrl = logoUrl,
        titleVariants = titleVariants,
        rawHid = rawHid,
    ),
    detailed = detailed,
)

class IosTrackingPerson internal constructor(value: TrackingPerson) {
    val id = value.id
    val name = value.name
    val image = value.image
    val url = value.url
    val role = value.role
    val voiceActors = value.voiceActors.map(::IosTrackingPerson)
}

class IosTrackingEntityExternalWork internal constructor(value: TrackingEntityExternalWork) {
    val id = value.id
    val title = value.title
    val role = value.role
    val url = value.url
}

class IosTrackingEntityProfile internal constructor(value: TrackingEntityProfile) {
    val identity = IosTrackingPerson(value.identity)
    val aliases = value.aliases
    val biography = value.biography
    val people = value.people.map(::IosTrackingPerson)
    val works = value.works.map(::IosTrackingRelated)
    val incomplete = value.incomplete
    val externalWorks = value.externalWorks.map(::IosTrackingEntityExternalWork)
}

class IosTrackingRelated internal constructor(value: TrackingRelated) {
    val item = IosTrackingItem(value.item)
    val relation = value.relation
}

class IosTrackingCommentReply internal constructor(value: TrackingCommentReply) {
    val id = value.id
    val author = value.author
    val avatarUrl = value.avatarUrl
    val userUrl = value.userUrl
    val postedAt = value.postedAt
    val content = value.content
}

class IosTrackingCommentThread internal constructor(value: TrackingCommentThread) {
    val id = value.id
    val author = value.author
    val avatarUrl = value.avatarUrl
    val userUrl = value.userUrl
    val rating = value.rating
    val status = value.status
    val postedAt = value.postedAt
    val content = value.content
    val replies = value.replies.map(::IosTrackingCommentReply)
    val replyTargetId = value.replyTargetId
    val title = value.title
    val url = value.url
    val body = value.body?.renderableText()
    val bodyIsMarkdown = value.body?.let { it.format != TrackingArticleFormat.PLAIN } == true
    val bodyUsesSpoilerMarkup = value.body?.usesSpoilerMarkup() == true
}

class IosTrackingReview internal constructor(value: TrackingReview) {
    val id = value.id
    val title = value.title.takeUnless { value.isSpoiler }.orEmpty()
    val author = value.author
    val avatarUrl = value.avatarUrl
    val userUrl = value.userUrl
    val postedAt = value.postedAt
    val excerpt = value.excerpt.takeUnless { value.isSpoiler }.orEmpty()
    val body = value.body?.renderableText()
    val bodyIsMarkdown = value.body?.let { it.format != TrackingArticleFormat.PLAIN } == true
    val bodyUsesSpoilerMarkup = value.body?.usesSpoilerMarkup() == true
    val url = value.url
    val repliesCount = value.repliesCount
    val rating = value.rating
    val isSpoiler = value.isSpoiler
}

private fun TrackingArticleBody.renderableText(): String = when (format) {
    TrackingArticleFormat.SHIKIMORI_BBCODE -> shikimoriArticleMarkdown(text)
    TrackingArticleFormat.MANGAUPDATES_BBCODE -> mangaUpdatesArticleMarkdown(text)
    else -> text
}

private fun TrackingArticleBody.usesSpoilerMarkup(): Boolean = when (format) {
    TrackingArticleFormat.ANILIST_MARKDOWN, TrackingArticleFormat.SHIKIMORI_BBCODE,
    TrackingArticleFormat.MANGAUPDATES_BBCODE -> true
    else -> false
}

object IosTrackingArticleMarkdown {
    fun bangumiBlogBlocks(html: String): List<IosBangumiBlogBlock> =
        org.skepsun.kototoro.tracking.discovery.parseBangumiBlogArticle(html).map {
            IosBangumiBlogBlock(it.text, it.imageUrl)
        }

    fun blocks(text: String): List<IosTrackingReviewBlock> = parseMarkdownBlocks(text).map { block ->
        when (block) {
            is MarkdownBlock.Heading -> IosTrackingReviewBlock("heading", block.text, block.level)
            is MarkdownBlock.Paragraph -> IosTrackingReviewBlock("paragraph", block.text)
            is MarkdownBlock.Quote -> IosTrackingReviewBlock("quote", block.text)
            is MarkdownBlock.ListItem -> IosTrackingReviewBlock("list", block.text, block.depth, block.marker)
            is MarkdownBlock.Code -> IosTrackingReviewBlock("code", block.text, marker = block.language.orEmpty())
            MarkdownBlock.Rule -> IosTrackingReviewBlock("rule", "")
            is MarkdownBlock.Table -> IosTrackingReviewBlock(
                "table",
                "",
                header = block.header,
                rows = block.rows.map(::IosTrackingReviewTableRow),
                alignments = block.alignments.map { it.name },
            )
        }
    }
}

class IosBangumiBlogBlock internal constructor(val text: String, val imageUrl: String?)

class IosTrackingReviewBlock internal constructor(
    val kind: String,
    val text: String,
    val depth: Int = 0,
    val marker: String = "",
    val header: List<String> = emptyList(),
    val rows: List<IosTrackingReviewTableRow> = emptyList(),
    val alignments: List<String> = emptyList(),
)

class IosTrackingReviewTableRow internal constructor(val cells: List<String>)

class IosTrackingCommunityPost internal constructor(value: TrackingCommunityPost) {
    val id = value.id
    val service = value.service
    val mediaKind = value.mediaKind
    val kind = value.kind
    val title = value.title
    val content = value.content
    val author = value.author
    val authorAvatarUrl = value.authorAvatarUrl
    val authorUrl = value.authorUrl
    val postedAt = value.postedAt
    val rating = value.rating
    val url = value.url
    val repliesCount = value.repliesCount
    val replyTargetId = value.replyTargetId
    val subject = value.subject?.let(::IosTrackingItem)
}

class IosTrackingCommunityPage internal constructor(value: TrackingCommunityPage) {
    val posts = value.posts.map(::IosTrackingCommunityPost)
    val hasMore = value.hasMore
}

class IosTrackingEpisode internal constructor(value: TrackingEpisode) {
    val id = value.id
    val number = value.number
    val title = value.title
    val originalTitle = value.originalTitle
    val airDate = value.airDate
    val duration = value.duration
    val summary = value.summary
}

class IosTrackingSupplement internal constructor(value: TrackingSupplement) {
    val characters = value.characters.map(::IosTrackingPerson)
    val staff = value.staff.map(::IosTrackingPerson)
    val related = value.related.map(::IosTrackingRelated)
    val recommendations = value.recommendations.map(::IosTrackingRelated)
    val comments = value.comments.map(::IosTrackingCommentThread)
    val reviews = value.reviews.map(::IosTrackingReview)
    val logoUrl = value.logoUrl
    val episodes = value.episodes.map(::IosTrackingEpisode)
}

internal fun trackingSiteTitle(service: Int): String =
    PublicTrackingSite.entries.firstOrNull { it.id == service }?.title
        ?: when (service) {
            1 -> "Shikimori"
            3 -> "MyAnimeList"
            6 -> "MangaUpdates"
            7 -> "SIMKL"
            else -> localized("追踪网站")
        }

/** Native composition root; HTTP/parsing and binding/display rules live in the shared modules. */
class IosTracking internal constructor(
    private val library: IosLibrary,
    private val fetchDetails: suspend (PublicTrackingSite, Long, String) -> TrackingMetadata = { site, id, kind ->
        api.details(site, id, kind)
    },
) {
    private val store = SourceTracking(library.database)
    private val batch = FavouriteCatalogBatch(library.database)

    @Throws(Exception::class)
    suspend fun previewFavouriteSite(
        service: Int,
        contents: List<IosSourceContent>,
        previous: IosFavouriteReview?,
        cancellation: IosCancellation,
        listener: IosFavouriteSearchListener,
    ): IosFavouriteReview = coroutineScope {
        // Cancelling a Swift Task alone doesn't cancel the Kotlin suspend function.
        val searchJob = coroutineContext.job
        val registration = cancellation.signal.invokeOnCompletion { searchJob.cancel() }
        try {
            ensureActive()
            previewBatch(service, contents, previous, listener)
        } finally {
            registration.dispose()
        }
    }

    private suspend fun previewBatch(
        service: Int,
        contents: List<IosSourceContent>,
        previous: IosFavouriteReview?,
        listener: IosFavouriteSearchListener,
    ): IosFavouriteReview {
        val provider = site(service)
        val review = previous?.value ?: FavouriteCatalogueReview()
        val works = review.sites[service]?.remaining ?: contents.filter { provider.supports(it.mediaKind) }.map {
            val work = it.value
            CatalogueFavourite(work.id, work.source.name, work.url, work.title, work.altTitles, it.mediaKind)
        }
        val page = batch.preview(service, works, onProgress = {
            listener.onProgress(it.completed, it.total, it.matched, it.failed)
        }) { work ->
            api.searchPage(provider, work.title.trim(), work.kind, 1).items
                .filter { it.mediaKind == work.kind }.map { it.toEntity() }
        }
        return IosFavouriteReview(review.append(service, page))
    }

    @Throws(Exception::class)
    suspend fun applyFavouriteLinks(review: IosFavouriteReview, keys: List<String>): Int =
        batch.apply(review.value.selected(keys.toSet()))

    val sites: List<IosTrackingSite> = listOf(PublicTrackingSite.BANGUMI, PublicTrackingSite.ANILIST,
        PublicTrackingSite.MAL, PublicTrackingSite.KITSU, PublicTrackingSite.SHIKIMORI,
        PublicTrackingSite.MANGAUPDATES, PublicTrackingSite.SIMKL, PublicTrackingSite.TMDB,
        PublicTrackingSite.DOUBAN, PublicTrackingSite.MANGABAKA, PublicTrackingSite.COMICK).map(::IosTrackingSite)
    val accounts by lazy { IosTrackingAccounts(library, client) }

    fun recommendationSections(service: Int, mediaKind: String): List<IosTrackingSection> {
        val provider = site(service)
        if (!provider.supportsCharts(mediaKind)) return emptyList()
        val supported = TrackingSectionIds.supported(provider, mediaKind)
        return buildList {
            if (TrackingSectionIds.POPULAR in supported) add(IosTrackingSection("popular", localized("热门作品")))
            if (TrackingSectionIds.RATING in supported) add(IosTrackingSection("rating", localized("高分作品")))
            if (TrackingSectionIds.CALENDAR in supported) add(IosTrackingSection("calendar", localized("每日放送")))
            if (TrackingSectionIds.CALENDAR_TV in supported) add(IosTrackingSection("calendar_tv", localized("每日播出 · 剧集")))
        }
    }

    @Throws(Exception::class)
    suspend fun recommendations(service: Int, mediaKind: String, category: String, weekday: Int,
        page: Int, dayStart: Long, dayEnd: Long): List<IosTrackingItem> = request {
        api.recommendations(site(service), mediaKind, category, weekday, page,
            TrackingScheduleDay(dayStart, dayEnd)).map(::IosTrackingItem)
    }

    @Throws(Exception::class)
    suspend fun recommendationsPage(service: Int, mediaKind: String, category: String, weekday: Int,
        page: Int, dayStart: Long, dayEnd: Long): IosTrackingPage = request {
        IosTrackingPage(api.recommendationsPage(site(service), mediaKind, category, weekday, page,
            TrackingScheduleDay(dayStart, dayEnd)))
    }

    /** The site's native sections ([IosTrackingDiscovery.sections]). */
    fun discoverySections(service: Int, mediaKind: String): List<IosTrackingDiscoverySection> =
        IosTrackingDiscovery.sections(service, mediaKind)

    /**
     * One page of a native section. [IosTrackingPage.hasMore] follows the site's raw page: keep paging while it is
     * true even when filtering left this page short or empty.
     */
    @Throws(Exception::class)
    suspend fun sectionPage(service: Int, mediaKind: String, query: IosTrackingQuery): IosTrackingPage = request {
        IosTrackingPage(api.sectionPage(site(service), mediaKind, query.toQuery()))
    }

    fun supportsBookReleases(service: Int, mediaKind: String): Boolean = site(service).supportsBookReleases(mediaKind)

    /**
     * Recently released single volumes up to [today] (yyyy-MM-dd, the device's local date), newest first, as far back
     * as the release lead looks; `IosBrowseHome.newReleases` picks the ones to show. [onPartial] receives the volumes
     * found so far (without their series) while the slow listing is still being read.
     */
    @Throws(Exception::class)
    suspend fun bookReleases(
        service: Int,
        mediaKind: String,
        today: String,
        onPartial: (List<IosTrackingItem>) -> Unit,
    ): List<IosTrackingItem> = request {
        api.bookReleases(
            site(service), mediaKind, BrowseHomeRules.releaseWindowStart(today), today,
            onPartial = { partial -> onPartial(partial.map(::IosTrackingItem)) },
        ).map(::IosTrackingItem)
    }

    fun supportsBookTrends(service: Int, mediaKind: String): Boolean = site(service).supportsBookTrends(mediaKind)

    @Throws(Exception::class)
    suspend fun bookTrends(service: Int, mediaKind: String): List<IosTrackingItem> = request {
        api.bookTrends(site(service), mediaKind).map(::IosTrackingItem)
    }

    @Throws(Exception::class)
    suspend fun browse(service: Int, mediaKind: String, popular: Boolean, page: Int): List<IosTrackingItem> = request {
        api.browse(site(service), mediaKind, popular, page).map(::IosTrackingItem)
    }

    @Throws(Exception::class)
    suspend fun searchPage(service: Int, query: String, mediaKind: String, page: Int): IosTrackingPage = request {
        IosTrackingPage(api.searchPage(site(service), query, mediaKind, page))
    }

    @Throws(Exception::class)
    suspend fun details(item: IosTrackingItem, mediaKind: String): IosTrackingItem = request {
        IosTrackingItem(resolveDetails(item, mediaKind), detailed = true)
    }

    @Throws(Exception::class)
    suspend fun videosPage(query: String, remoteType: String, page: Int): IosTrackingPage = request {
        IosTrackingPage(api.videosPage(query, remoteType, page))
    }

    @Throws(Exception::class)
    suspend fun supplement(item: IosTrackingItem): IosTrackingSupplement = request {
        IosTrackingSupplement(api.supplement(site(item.service), item.value.remoteId, item.mediaKind, item.remoteType))
    }

    fun supportsSeparateEntityRails(item: IosTrackingItem): Boolean =
        item.service in listOf(PublicTrackingSite.KITSU.id, PublicTrackingSite.MAL.id, PublicTrackingSite.MANGAUPDATES.id)

    @Throws(Exception::class)
    suspend fun entityRails(item: IosTrackingItem, cancellation: IosCancellation): IosTrackingSupplement = request {
        coroutineScope {
            val loadJob = coroutineContext.job
            val registration = cancellation.signal.invokeOnCompletion { loadJob.cancel() }
            try {
                IosTrackingSupplement(api.entityRails(site(item.service), item.value.remoteId, item.mediaKind))
            } finally {
                registration.dispose()
            }
        }
    }

    @Throws(Exception::class)
    suspend fun entityProfile(
        service: Int,
        character: Boolean,
        remoteId: String,
        cancellation: IosCancellation,
    ): IosTrackingEntityProfile? = request {
        val id = remoteId.toLongOrNull()?.takeIf { it > 0 } ?: return@request null
        val kind = if (character) TrackingEntityKind.CHARACTER else TrackingEntityKind.PERSON
        coroutineScope {
            val loadJob = coroutineContext.job
            val registration = cancellation.signal.invokeOnCompletion { loadJob.cancel() }
            try {
                api.entityProfile(site(service), kind, id)?.let(::IosTrackingEntityProfile)
            } finally {
                registration.dispose()
            }
        }
    }

    fun supportsCommunity(service: Int, mediaKind: String): Boolean =
        PublicTrackingSite.entries.firstOrNull { it.id == service }?.let { api.supportsCommunity(it, mediaKind) } == true

    @Throws(Exception::class)
    suspend fun communityFeed(service: Int, mediaKind: String, kind: String, page: Int): IosTrackingCommunityPage = request {
        IosTrackingCommunityPage(api.communityFeed(site(service), mediaKind, kind, page))
    }

    @Throws(Exception::class)
    suspend fun bindings(content: IosSourceContent): List<IosTrackingItem> =
        store.bindings(content.value.id).map { IosTrackingItem(it.toMetadata(content.mediaKind)) }

    /**
     * The local work [item] is bound to, so a tracking details page can open its chapters without searching sources.
     * Manual links win over automatic ones, then the newest; account (scrobbling) rows are the fallback. Only works of
     * the item's media kind count, because some sites reuse an ID for an anime and a manga. Null when none is saved.
     */
    @Throws(Exception::class)
    suspend fun boundContent(item: IosTrackingItem): IosSourceContent? {
        val remoteId = item.value.remoteId
        val links = library.database.getTrackingSiteDao().findLinksByRemoteId(item.service, remoteId)
            .sortedWith(compareByDescending<org.skepsun.kototoro.core.db.entity.TrackingSiteLinkEntity> { it.isManual }
                .thenByDescending { it.updatedAt })
            .map { it.mangaId }
        val accounts = library.database.getScrobblingDao().findAllByTargetId(item.service, remoteId)
            .map { it.mangaId }
        for (id in (links + accounts).filter { it != 0L }.distinct()) {
            val content = library.records.find(id) ?: continue
            if (mediaKindOf(content.source.contentType) != item.mediaKind) continue
            return IosSourceContent(content, store.selected(id))
        }
        return null
    }

    @Throws(Exception::class)
    suspend fun selected(content: IosSourceContent): IosTrackingItem? =
        store.selected(content.value.id)?.let { IosTrackingItem(it.toMetadata(content.mediaKind)) }

    @Throws(Exception::class)
    suspend fun decorate(content: IosSourceContent): IosSourceContent =
        IosSourceContent(content.value, store.selected(content.value.id))

    @Throws(Exception::class)
    suspend fun bind(content: IosSourceContent, item: IosTrackingItem) = bind(content, item, useMetadata = true)

    /** [useMetadata] decides whether the site's work also becomes the details page's display data. */
    @Throws(Exception::class)
    suspend fun bind(content: IosSourceContent, item: IosTrackingItem, useMetadata: Boolean) {
        // Search results must resolve before changing display authority; previews already hold complete details.
        val details = if (item.detailed) item.value else {
            request { resolveDetails(item, content.mediaKind) }
        }
        require(details.mediaKind == content.mediaKind) { localized("作品类型不匹配，请选择相同类型的作品资料") }
        library.saveDetails(content)
        store.bind(content.value, details.toEntity(), useMetadata)
    }

    @Throws(Exception::class)
    suspend fun select(content: IosSourceContent, item: IosTrackingItem?) =
        store.select(content.value, item?.service, item?.value?.remoteId)

    @Throws(Exception::class)
    suspend fun unbind(content: IosSourceContent, service: Int) {
        store.unbind(content.value, service)
        accounts.stopTracking(content, service)
    }

    internal suspend fun selected(ids: List<Long>): Map<Long, TrackingSiteItemEntity> = store.selected(ids)

    private fun site(id: Int) = PublicTrackingSite.entries.firstOrNull { it.id == id }
        ?: error(localized("此追踪网站尚不支持在线检索"))

    private suspend fun resolveDetails(item: IosTrackingItem, kind: String): TrackingMetadata =
        if (item.service in listOf(7, 9, 10) && item.remoteType != null) {
            api.details(site(item.service), item.value.remoteId, kind, item.remoteType!!)
        } else {
            fetchDetails(site(item.service), item.value.remoteId, kind)
        }

    private suspend fun <T> request(block: suspend () -> T): T = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: HttpRequestTimeoutException) {
        throw IllegalStateException(localized("连接超时，请重试或切换网站"), error)
    } catch (error: ResponseException) {
        throw IllegalStateException(localized("网站暂时无法响应（HTTP %@），请稍后重试", error.response.status.value), error)
    } catch (error: Exception) {
        throw IllegalStateException(localized("暂时无法读取作品资料，请检查网络或切换网站"), error)
    }

    internal companion object {
        @OptIn(kotlin.experimental.ExperimentalNativeApi::class)
        val client by lazy {
            HttpClient(Darwin) {
                // Test-only loopback routing; release builds always use the device's network configuration.
                if (Platform.isDebugBinary) {
                    val address = NSProcessInfo.processInfo.environment["KOTOTORO_TRACKING_TEST_PROXY"] as? String
                    if (!address.isNullOrBlank()) {
                        val proxyUrl = Url(address)
                        require(proxyUrl.host in listOf("127.0.0.1", "localhost", "::1"))
                        engine {
                            proxy = ProxyBuilder.http(proxyUrl)
                            // Ktor 3.5 only populates the HTTP keys; HTTPS requests also need CONNECT routing.
                            configureSession {
                                connectionProxyDictionary = connectionProxyDictionary.orEmpty() + mapOf<Any?, Any?>(
                                    "HTTPSEnable" to 1,
                                    "HTTPSProxy" to proxyUrl.host,
                                    "HTTPSPort" to proxyUrl.port,
                                )
                            }
                        }
                    }
                }
                expectSuccess = true
                install(HttpTimeout) { connectTimeoutMillis = 15_000; requestTimeoutMillis = 30_000 }
                defaultRequest { header("User-Agent", "Kototoro-iOS/1.0") }
            }
        }
        val api: PublicTrackingApi get() {
            val ids = trackingClients.mapValues { it.value.clientId }.toMutableMap()
            NSUserDefaults.standardUserDefaults.stringForKey("tracking.tmdb.apiKey")
                ?.trim()
                ?.takeIf(String::isNotBlank)
                ?.let { ids[PublicTrackingSite.TMDB.id] = it }
            return PublicTrackingApi(
                client,
                ids,
                NSUserDefaults.standardUserDefaults.stringForKey("tracking.bangumi.apiBase") ?: "https://api.bgm.tv",
                titleLanguage = ::iosTrackerRequestLanguage,
            )
        }
    }
}

internal fun TrackingMetadata.toEntity(): TrackingSiteItemEntity {
    val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
    return TrackingSiteItemEntity(
        service = service,
        remoteId = remoteId,
        title = title,
        altTitles = encodeTrackingStrings(alternateTitles),
        titleVariantsJson = org.skepsun.kototoro.tracking.domain.encodeTrackerTitles(titleVariants),
        primaryTitle = null,
        secondaryTitle = null,
        rating = score,
        scoreMax = scoreMax,
        rank = null,
        summary = description,
        progressText = null,
        updatedAtText = null,
        tags = encodeTrackingStrings(tags),
        year = year,
        authors = encodeTrackingStrings(authors),
        coverUrl = coverUrl,
        totalEpisodes = totalChapters,
        publishDate = null,
        siteUrl = url,
        cachedAt = now,
        updatedAt = now,
        remoteHid = rawHid,
    )
}

private fun TrackingSiteItemEntity.toMetadata(kind: String) = TrackingMetadata(service, remoteId, title,
    decodeTrackingStrings(altTitles), coverUrl, summary, rating, scoreMax ?: 10f, decodeTrackingStrings(tags),
    decodeTrackingStrings(authors), year, totalEpisodes, siteUrl.orEmpty(), kind,
    when (service) {
        7 -> when {
            siteUrl?.contains("/movies/") == true -> "movies"
            siteUrl?.contains("/tv/") == true -> "tv"
            else -> "anime"
        }
        9 -> if (remoteId and 1L == 1L) "tv" else "movie"
        10 -> if (kind != "VIDEO" || siteUrl?.contains("book.douban.com") == true) "book" else "movie"
        else -> null
    }, titleVariants = org.skepsun.kototoro.tracking.domain.decodeTrackerTitles(titleVariantsJson), rawHid = remoteHid)
