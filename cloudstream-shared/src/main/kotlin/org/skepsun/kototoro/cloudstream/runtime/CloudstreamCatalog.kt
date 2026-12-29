package org.skepsun.kototoro.cloudstream.runtime

import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.AnimeSearchResponse
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.EpisodeResponse
import com.lagradost.cloudstream3.LiveStreamLoadResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.Prerelease
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.ShowStatus
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TorrentLoadResponse
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.extractorApis
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import okhttp3.Interceptor
import org.skepsun.kototoro.cloudstream.model.CloudstreamSource
import org.skepsun.kototoro.core.source.SourceSite
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentExternalTrack
import org.skepsun.kototoro.parsers.model.ContentListFilter
import org.skepsun.kototoro.parsers.model.ContentListFilterCapabilities
import org.skepsun.kototoro.parsers.model.ContentListFilterOptions
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.model.ContentRating
import org.skepsun.kototoro.parsers.model.ContentState
import org.skepsun.kototoro.parsers.model.ContentTag
import org.skepsun.kototoro.parsers.model.ContentTagGroup
import org.skepsun.kototoro.parsers.model.RATING_UNKNOWN
import org.skepsun.kototoro.parsers.model.SortOrder
import org.skepsun.kototoro.parsers.util.longHashCode
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One Cloudstream provider (`MainAPI`) seen through Kototoro's content model: home sections and search as lists,
 * `load` as details with episodes, `loadLinks` as playable pages with subtitles. Shared by Android
 * (`CloudstreamContentRepository`) and the Windows source runtime; [platform] supplies logging and challenge handling.
 */
@OptIn(Prerelease::class)
class CloudstreamCatalog(
    val source: CloudstreamSource,
    private val platform: CloudstreamPlatform,
) {
    private val gateway = CloudstreamApiGateway(source, platform)
    private val terminalSearchPages = ConcurrentHashMap<String, Int>()
    private val terminalMainPagePages = ConcurrentHashMap<String, Int>()

    val sortOrders: Set<SortOrder> = setOf(SortOrder.RELEVANCE)

    val filterCapabilities: ContentListFilterCapabilities = ContentListFilterCapabilities(isSearchSupported = true)

    /** PAGE_INDEX paging: offset 0 is page 1. A blank query lists the home sections (one, if a section tag is set). */
    suspend fun getList(offset: Int, filter: ContentListFilter?): List<Content> {
        val query = filter?.query?.trim().orEmpty()
        platform.debug(
            "getList source=${source.displayName} offset=$offset query=${query.takeIf { it.isNotBlank() }} " +
                "hasMainPage=${source.api.hasMainPage} mainPageCount=${source.api.mainPage.size} filter=$filter",
        )
        if (query.isBlank()) {
            if (source.api.hasMainPage) return loadMainPage(offset, filter)
            platform.debug("getList returning empty because query is blank for source=${source.displayName}")
            return emptyList()
        }
        val page = (offset + 1).coerceAtLeast(1)
        val searchKey = query.lowercase()
        if (page > (terminalSearchPages[searchKey] ?: Int.MAX_VALUE)) return emptyList()
        val result = executeWithChallenge(source.api.mainUrl, "search") {
            gateway.search(query, page)
        } ?: error("Cloudstream search returned null: source=${source.displayName} query=$query page=$page")
        if (!result.hasNext) terminalSearchPages[searchKey] = page
        platform.debug(
            "search result source=${source.displayName} query=$query page=$page items=${result.items.size} " +
                "hasNext=${result.hasNext}",
        )
        return result.items.map { it.toKotoContent() }
    }

    suspend fun getDetails(manga: Content): Content {
        val response = executeWithChallenge(manga.url, "load") {
            gateway.load(toSite(manga.url))
        } ?: error("Cloudstream load returned null: source=${source.displayName} url=${manga.url}")
        val chapters = mapCloudstreamChapters(response, source)
        platform.debug(
            "load result source=${source.displayName} url=${manga.url} name=${response.name} " +
                "type=${response::class.simpleName} chapters=${chapters.size} respUrl=${response.url}",
        )
        return manga.copy(
            title = response.name.ifBlank { manga.title },
            altTitles = response.toAlternativeTitles().ifEmpty { manga.altTitles },
            publicUrl = response.url.ifBlank { manga.publicUrl },
            rating = response.score.toKotoRating() ?: manga.rating,
            contentRating = response.contentRating.toKotoContentRating() ?: manga.contentRating,
            coverUrl = response.posterUrl ?: manga.coverUrl,
            largeCoverUrl = response.backgroundPosterUrl ?: response.posterUrl ?: manga.largeCoverUrl,
            description = response.plot ?: manga.description,
            tags = response.tags.orEmpty().map { ContentTag(it, it, source) }.toSet().ifEmpty { manga.tags },
            state = response.toKotoState() ?: manga.state,
            authors = manga.authors,
            chapters = chapters,
            sourceData = response.toContentMetadata(manga.sourceData, source.name),
        )
    }

    suspend fun getPages(chapter: ContentChapter): List<ContentPage> =
        getPlaybackLinks(chapter).map { it.page }

    /** Playable links of an episode; a direct media URL stands in when the plugin resolves none. */
    suspend fun getPlaybackLinks(chapter: ContentChapter): List<CloudstreamPlaybackEvent.Link> {
        val links = resolveVideoLinks(chapter)
        if (links.isNotEmpty()) return links
        if (chapter.url.isDirectPlayableUrl()) {
            platform.debug("loadLinks empty, falling back to direct url source=${source.displayName} url=${chapter.url}")
            val page = ContentPage(id = chapter.id, url = chapter.url, preview = null, source = source)
            val path = page.url.substringBefore('?').substringBefore('#')
            val type = when {
                path.endsWith(".mpd", ignoreCase = true) -> ExtractorLinkType.DASH
                path.endsWith(".m3u8", ignoreCase = true) -> ExtractorLinkType.M3U8
                else -> ExtractorLinkType.VIDEO
            }
            return listOf(CloudstreamPlaybackEvent.Link(page, type))
        }
        platform.warn("loadLinks resolved no playable links source=${source.displayName} url=${chapter.url}")
        return emptyList()
    }

    /** Links and subtitles as the plugin finds them, for players that start before `loadLinks` returns. */
    fun playbackEvents(chapter: ContentChapter, clearCache: Boolean = false): Flow<CloudstreamPlaybackEvent> {
        // Forgets what was remembered before this flow; what its own first collection finds is good for the next one.
        val clearOnce = AtomicBoolean(clearCache)
        return channelFlow { resolveVideoLinks(chapter, clearOnce) { event -> trySend(event) } }
    }

    /** The provider's home sections, offered as one exclusive tag group. */
    fun getFilterOptions(): ContentListFilterOptions {
        val sectionTags = source.api.mainPage.mapIndexedNotNull { index, page ->
            page.name.takeIf { it.isNotBlank() }?.let { name -> ContentTag(title = name, key = sectionTagKey(index), source = source) }
        }.toSet()
        if (sectionTags.isEmpty()) return ContentListFilterOptions()
        return ContentListFilterOptions(
            availableTags = sectionTags,
            tagGroups = listOf(ContentTagGroup(title = "分区", tags = sectionTags, isExclusive = true)),
        )
    }

    /** The provider's own recommendations kept from `load`; empty when it gave none (hosts may search instead). */
    fun getRecommendations(seed: Content): List<Content> =
        CloudstreamMetadataCodec.decodeContent(seed.sourceData)?.recommendations.orEmpty().map { it.toKotoContent() }

    private fun site(): SourceSite? = CloudstreamRequestScope.siteOverride(source)

    /** An address (or episode data) as the plugin should get it, and as it is saved; see [SourceSite]. */
    private fun toSite(text: String): String = site()?.toSite(text) ?: text

    private fun toOriginal(text: String): String = site()?.toOriginal(text) ?: text

    private fun SearchResponse.toKotoContent(
        mainPageRequest: MainPageRequest? = null,
        homeRowName: String? = null,
        horizontalImages: Boolean? = null,
    ): Content {
        val type = type ?: TvType.Movie
        val savedUrl = toOriginal(url)
        CloudstreamArtworkHeaders.remember(source.name, posterUrl, posterHeaders)
        return Content(
            id = cloudstreamStableId("${source.name}|content|$savedUrl"),
            title = name,
            altTitles = buildSet {
                if (this@toKotoContent is AnimeSearchResponse) otherName?.takeIf { it.isNotBlank() }?.let(::add)
            },
            url = savedUrl,
            publicUrl = url,
            rating = score.toKotoRating() ?: RATING_UNKNOWN,
            contentRating = null,
            coverUrl = posterUrl,
            tags = emptySet(),
            state = null,
            authors = emptySet(),
            largeCoverUrl = posterUrl,
            description = null,
            chapters = null,
            source = source,
            sourceData = CloudstreamMetadataCodec.encodeContent(
                CloudstreamContentMetadata(
                    type = type.name,
                    posterHeaders = CloudstreamArtworkHeaders.persistable(posterHeaders),
                    quality = quality?.name,
                    providerId = id,
                    mainPageRequestName = mainPageRequest?.name,
                    mainPageRequestData = mainPageRequest?.data,
                    homeRowName = homeRowName,
                    horizontalImages = horizontalImages,
                ),
            ),
        )
    }

    private fun CloudstreamRecommendationMetadata.toKotoContent(): Content {
        CloudstreamArtworkHeaders.remember(source.name, posterUrl, posterHeaders)
        val savedUrl = toOriginal(url)
        return Content(
            id = cloudstreamStableId("${source.name}|content|$savedUrl"),
            title = name,
            altTitles = emptySet(),
            url = savedUrl,
            publicUrl = url,
            rating = score ?: RATING_UNKNOWN,
            contentRating = null,
            coverUrl = posterUrl,
            tags = emptySet(),
            state = null,
            authors = emptySet(),
            largeCoverUrl = posterUrl,
            description = null,
            chapters = null,
            source = source,
            sourceData = CloudstreamMetadataCodec.encodeContent(CloudstreamContentMetadata(type = type, posterHeaders = posterHeaders)),
        )
    }

    private fun LoadResponse.toKotoState(): ContentState? {
        if (comingSoon) return ContentState.UPCOMING
        return when ((this as? EpisodeResponse)?.showStatus) {
            ShowStatus.Ongoing -> ContentState.ONGOING
            ShowStatus.Completed -> ContentState.FINISHED
            null -> null
        }
    }

    private fun String?.toKotoContentRating(): ContentRating? =
        this?.takeIf { it.contains("18", true) || it.contains("adult", true) }?.let { ContentRating.ADULT }

    private fun sectionTagKey(index: Int): String = "$SECTION_TAG_PREFIX$index"

    private fun parseSectionTagIndex(key: String): Int? =
        if (!key.startsWith(SECTION_TAG_PREFIX)) null else key.removePrefix(SECTION_TAG_PREFIX).toIntOrNull()

    private fun ContentChapter.directLinkType(): ExtractorLinkType? = CloudstreamMetadataCodec.decodeEpisode(sourceData)
        ?.linkType
        ?.let { runCatching { ExtractorLinkType.valueOf(it) }.getOrNull() }
        ?: when {
            url.startsWith("magnet:", ignoreCase = true) -> ExtractorLinkType.MAGNET
            url.isCloudstreamTorrentLocator() -> ExtractorLinkType.TORRENT
            else -> null
        }

    // Chapter IDs are scoped to a title, while this cache is shared across all titles.
    // Links found at one address of the source are no use at another.
    private fun ContentChapter.playbackCacheKey() =
        Triple(this@CloudstreamCatalog.source.name, id, url + site()?.address.orEmpty())

    private suspend fun resolveVideoLinks(
        chapter: ContentChapter,
        clearOnce: AtomicBoolean = AtomicBoolean(false),
        onEvent: ((CloudstreamPlaybackEvent) -> Unit)? = null,
    ): List<CloudstreamPlaybackEvent.Link> {
        platform.debug(
            "loadLinks start source=${source.displayName} chapterId=${chapter.id} chapterTitle=${chapter.title} " +
                "locator=${chapter.url} branch=${chapter.branch}",
        )
        if (platform.isDebug) {
            platform.debug(
                "loadLinks extractors source=${source.displayName} total=${synchronized(extractorApis) { extractorApis.size }}",
            )
        }
        val directLinkType = chapter.directLinkType()
        if (directLinkType == ExtractorLinkType.MAGNET || directLinkType == ExtractorLinkType.TORRENT) {
            val page = ContentPage(
                id = cloudstreamStableId("${chapter.id}|${chapter.url}"),
                url = chapter.url,
                preview = null,
                playbackLabel = chapter.title,
                source = source,
            )
            val link = CloudstreamPlaybackEvent.Link(page, directLinkType)
            platform.linksAtHand()
            onEvent?.invoke(link)
            return listOf(link)
        }
        val cacheKey = chapter.playbackCacheKey()
        val snapshot = playbackCache.prepare(cacheKey, clearOnce)
        return try {
            if (snapshot.links.isNotEmpty() || snapshot.isLoading) platform.linksAtHand()
            loadVideoLinks(chapter, cacheKey, snapshot, onEvent)
        } finally {
            playbackCache.release(cacheKey)
        }
    }

    private suspend fun loadVideoLinks(
        chapter: ContentChapter,
        cacheKey: Triple<String, Long, String>,
        snapshot: CloudstreamLinkSessionCache.Snapshot<ExtractorLink, SubtitleFile>,
        onEvent: ((CloudstreamPlaybackEvent) -> Unit)?,
    ): List<CloudstreamPlaybackEvent.Link> {
        val subtitles = LinkedHashMap<String, SubtitleFile>().apply { snapshot.subtitles.forEach { put(it.url, it) } }
        val links = LinkedHashMap<String, ExtractorLink>().apply {
            snapshot.links.filterNot { it.url.isMissingCloudstreamUrl() }.forEach { put(it.url, it) }
        }
        // Extractors may report links/subtitles concurrently (e.g. providers using amap), and a late callback can
        // still arrive after loadLinks returns, so every read and write of these two maps holds this lock.
        val callbackLock = Any()
        fun playableLinks() = synchronized(callbackLock) { links.values.filter { it.type in PLAYABLE_LINK_TYPES } }
        fun SubtitleFile.toTrack() = ContentExternalTrack(url = toSite(url), lang = lang, headers = headers)
        fun ExtractorLink.resolveVideoInterceptor(): Interceptor? = runCatching {
            APIHolder.getApiFromNameNull(source)?.getVideoInterceptor(this)
                ?: this@CloudstreamCatalog.source.api.getVideoInterceptor(this)
        }.onFailure { error ->
            val sanitizedUrl = url.substringBefore('?').substringBefore('#')
            platform.warn(
                "getVideoInterceptor failed source=${this@CloudstreamCatalog.source.displayName} " +
                    "linkSource=$source url=$sanitizedUrl",
                error,
            )
        }.getOrNull()
        fun ExtractorLink.toPlaybackLink() = CloudstreamPlaybackEvent.Link(
            page = ContentPage(
                id = cloudstreamStableId("${chapter.id}|$name|$url"),
                url = toSite(url),
                preview = null,
                headers = getAllHeaders().withUserAgent(this@CloudstreamCatalog.source)
                    .mapValues { (name, value) -> if (name.lowercase() in SITE_HEADERS) toSite(value) else value },
                externalSubtitleTracks = synchronized(callbackLock) { subtitles.values.map { it.toTrack() } },
                playbackLabel = name.takeIf(String::isNotBlank) ?: source.takeIf(String::isNotBlank),
                playbackQuality = quality.takeIf { it > 0 && it != Qualities.Unknown.value },
                // ExtractorLink has its own `source` (a provider name).
                source = this@CloudstreamCatalog.source,
            ),
            type = type,
            audioTracks = audioTracks.filterNot { it.url.isMissingCloudstreamUrl() }.map {
                ContentExternalTrack(url = toSite(it.url), lang = "", headers = it.headers.orEmpty().withUserAgent(this@CloudstreamCatalog.source))
            },
            videoInterceptor = resolveVideoInterceptor(),
        )
        snapshot.links.filter { it.type in PLAYABLE_LINK_TYPES }
            .forEach { onEvent?.invoke(it.toPlaybackLink()) }
        snapshot.subtitles.forEach { onEvent?.invoke(CloudstreamPlaybackEvent.Subtitle(it.toTrack())) }
        if (snapshot.saturated) {
            platform.debug("loadLinks using saturated cache source=${source.displayName} chapterId=${chapter.id}")
            return playableLinks().map { it.toPlaybackLink() }
        }
        var detectedChallenge: Throwable? = null
        suspend fun loadLinksOnce(): Boolean {
            val result = gateway.loadLinks(
                data = toSite(chapter.url),
                isCasting = false,
                subtitleCallback = { subtitle ->
                    if (subtitle.url.isBlank()) return@loadLinks
                    playbackCache.addSubtitle(cacheKey, subtitle.url, subtitle)
                    val isNew = synchronized(callbackLock) { subtitles.putIfAbsent(subtitle.url, subtitle) == null }
                    if (!isNew) return@loadLinks
                    onEvent?.invoke(CloudstreamPlaybackEvent.Subtitle(subtitle.toTrack()))
                },
                linkCallback = { link ->
                    if (link.url.isMissingCloudstreamUrl()) {
                        platform.debug("loadLinks rejected invalid url source=${source.displayName} name=${link.name}")
                        return@loadLinks
                    }
                    // Another call for the same episode may have remembered it first; this one found it all the same.
                    playbackCache.addLink(cacheKey, link.url, link)
                    val isNew = synchronized(callbackLock) { links.putIfAbsent(link.url, link) == null }
                    if (!isNew) return@loadLinks
                    if (link.type in PLAYABLE_LINK_TYPES) {
                        onEvent?.invoke(link.toPlaybackLink())
                    }
                    platform.debug(
                        "loadLinks link source=${source.displayName} name=${link.name} type=${link.type} " +
                            "quality=${link.quality} url=${link.url}",
                    )
                },
            )
            detectedChallenge = result.challenge ?: detectedChallenge
            return result.success
        }
        var success = false
        val firstError = runCatchingCancellable { success = loadLinksOnce() }.exceptionOrNull()
        var lastError = firstError
        var completed = firstError == null
        var challengeRetried = false
        if (firstError != null) {
            platform.error("loadLinks failed source=${source.displayName} url=${chapter.url}", firstError)
            val challenge = platform.findChallenge(firstError, source)
            if (challenge != null) {
                platform.warn(
                    "loadLinks challenge detected source=${source.displayName} url=${chapter.url} " +
                        "cookies=${platform.cookieSummary(chapter.url)}",
                )
                challengeRetried = true
                if (platform.resolveChallenge(challenge, chapter.url, "loadLinks")) {
                    val retry = runCatchingCancellable { loadLinksOnce() }
                        .onFailure {
                            lastError = it
                            platform.error("loadLinks retry failed source=${source.displayName}", it)
                        }
                    completed = retry.isSuccess
                    success = retry.getOrDefault(false)
                }
            }
        }
        if (!challengeRetried && playableLinks().isEmpty()) {
            detectedChallenge?.let { challenge ->
                platform.warn("loadLinks plugin fallbacks exhausted after a challenge source=${source.displayName}")
                if (platform.resolveChallenge(challenge, chapter.url, "loadLinks fallback")) {
                    val retry = runCatchingCancellable { loadLinksOnce() }
                        .onFailure {
                            lastError = it
                            platform.error("loadLinks fallback retry failed source=${source.displayName}", it)
                        }
                    completed = retry.isSuccess
                    success = retry.getOrDefault(false)
                }
            }
        }
        if (completed) playbackCache.finish(cacheKey)
        val playbackLinks = playableLinks().map { it.toPlaybackLink() }
        // An empty list would only say "no links"; a plugin that needs NewPipe can never find any here.
        val missingNewPipe = lastError?.takeIf { it.isMissingNewPipe() }
        if (playbackLinks.isEmpty() && missingNewPipe != null && !chapter.url.isDirectPlayableUrl()) {
            throw CloudstreamMissingNewPipeException(missingNewPipe)
        }
        // A direct media URL still plays without the plugin, so its failure is not the episode's.
        if (playbackLinks.isEmpty() && !chapter.url.isDirectPlayableUrl()) {
            (lastError.takeIf { !completed } ?: detectedChallenge)?.let { platform.linksFailed(it) }
        }
        if (platform.isDebug) {
            val counts = synchronized(callbackLock) {
                "subtitles=${subtitles.size} rawLinks=${links.size} types=${links.values.groupingBy { it.type }.eachCount()}"
            }
            platform.debug("loadLinks done source=${source.displayName} success=$success links=${playbackLinks.size} $counts")
        }
        return playbackLinks
    }

    private fun String.isDirectPlayableUrl(): Boolean {
        if (!startsWith("http://") && !startsWith("https://")) return false
        val lower = lowercase()
        return listOf(".m3u8", ".mp4", ".mkv", ".webm", ".mpd").any(lower::contains)
    }

    private suspend fun loadMainPage(offset: Int, filter: ContentListFilter?): List<Content> {
        val mainPages = source.api.mainPage
        if (mainPages.isEmpty()) {
            platform.warn("main page load skipped source=${source.displayName} because mainPage is empty")
            return emptyList()
        }
        val page = (offset + 1).coerceAtLeast(1)
        val selectedSectionIndex = filter?.tags
            ?.firstNotNullOfOrNull { tag -> parseSectionTagIndex(tag.key) }
            ?.takeIf { it in mainPages.indices }
        val requests = selectedSectionIndex?.let { listOf(mainPages[it]) } ?: mainPages
        gateway.prepareMainPageRequest()
        val responses = if (source.api.sequentialMainPage || requests.size == 1) {
            requests.mapIndexedNotNull { index, mainPage ->
                if (index > 0) delay(source.api.sequentialMainPageDelay)
                loadMainPageEntry(mainPage, index, page)
            }
        } else {
            coroutineScope {
                requests.mapIndexed { index, mainPage -> async { loadMainPageEntry(mainPage, index, page) } }
                    .awaitAll().filterNotNull()
            }
        }
        val aggregated = ArrayList<CloudstreamMainPageItem>()
        responses.forEach { entry ->
            platform.debug(
                "main page load source=${source.displayName} requestName=${entry.request.name} slot=${entry.slot} " +
                    "page=$page rows=${entry.response.items.size} hasNext=${entry.response.hasNext}",
            )
            entry.response.items.forEach { row ->
                row.list.forEach { item ->
                    aggregated += CloudstreamMainPageItem(item, entry.request, row.name, row.isHorizontalImages)
                }
            }
        }
        val deduped = aggregated.distinctBy { it.response.url }
        return deduped.map { item ->
            item.response.toKotoContent(
                mainPageRequest = item.request,
                homeRowName = item.rowName,
                horizontalImages = item.horizontalImages,
            )
        }.also { items ->
            if (items.isEmpty() && aggregated.isEmpty() && platform.isDebug) {
                requests.forEachIndexed { index, mainPage ->
                    platform.diagnoseEmptyMainPage(
                        source, MainPageRequest(mainPage.name, mainPage.data, mainPage.horizontalImages), index, page,
                    )
                }
            }
        }
    }

    private suspend fun loadMainPageEntry(
        page: com.lagradost.cloudstream3.MainPageData,
        slot: Int,
        requestPage: Int,
    ): CloudstreamMainPageResponse? {
        val request = MainPageRequest(page.name, page.data, page.horizontalImages)
        val terminalKey = "${request.name}\n${request.data}"
        if (requestPage > (terminalMainPagePages[terminalKey] ?: Int.MAX_VALUE)) return null
        val response = try {
            gateway.getMainPage(requestPage, request)
        } catch (error: Throwable) {
            val challenge = platform.findChallenge(error, source)
            platform.error(
                "main page load failed source=${source.displayName} requestName=${request.name} slot=$slot page=$requestPage",
                error,
            )
            throw challenge ?: error
        } ?: return null
        if (!response.hasNext) terminalMainPagePages[terminalKey] = requestPage
        return CloudstreamMainPageResponse(request, response, slot)
    }

    private suspend fun <T> executeWithChallenge(url: String, stage: String, block: suspend () -> T): T {
        return try {
            block()
        } catch (error: Throwable) {
            val challenge = platform.findChallenge(error, source) ?: throw error
            platform.warn("$stage challenge detected source=${source.displayName} url=$url", error)
            if (!platform.resolveChallenge(challenge, url, stage)) throw challenge
            block()
        }
    }

    companion object {
        private const val SECTION_TAG_PREFIX = "cloudstream-section:"
        private const val PLAYBACK_CACHE_TTL_MILLIS = 20 * 60 * 1000L
        private val PLAYABLE_LINK_TYPES = setOf(
            ExtractorLinkType.VIDEO,
            ExtractorLinkType.DASH,
            ExtractorLinkType.M3U8,
            ExtractorLinkType.TORRENT,
            ExtractorLinkType.MAGNET,
        )
        private val SITE_HEADERS = setOf("referer", "origin")
        private val playbackCache =
            CloudstreamLinkSessionCache<Triple<String, Long, String>, ExtractorLink, SubtitleFile>(PLAYBACK_CACHE_TTL_MILLIS)
    }
}

fun mapCloudstreamChapters(response: LoadResponse, source: CloudstreamSource): List<ContentChapter> {
    val site = CloudstreamRequestScope.siteOverride(source)
    fun saved(locator: String) = site?.toOriginal(locator) ?: locator
    val (locator, singleLinkType) = when (response) {
        is MovieLoadResponse -> response.dataUrl to null
        is LiveStreamLoadResponse -> response.dataUrl to null
        is TorrentLoadResponse -> response.torrent?.takeIf { it.isNotBlank() }
            ?.let { it to ExtractorLinkType.TORRENT }
            ?: response.magnet?.let { it to ExtractorLinkType.MAGNET }
            ?: (null to null)
        else -> null to null
    }
    val singleLocator = locator?.let(::saved)
    if (singleLocator != null) {
        if (singleLocator.isBlank()) return emptyList()
        return listOf(
            ContentChapter(
                id = cloudstreamStableId("${source.name}|${response::class.simpleName}|$singleLocator"),
                title = response.name,
                number = 1f,
                volume = 1,
                url = singleLocator,
                scanlator = null,
                uploadDate = 0L,
                branch = null,
                source = source,
                sourceData = singleLinkType?.let { linkType ->
                    CloudstreamMetadataCodec.encodeEpisode(CloudstreamEpisodeMetadata(linkType = linkType.name))
                },
            ),
        )
    }

    val groupedEpisodes = when (response) {
        is TvSeriesLoadResponse -> listOf(
            DubStatus.None to response.episodes.sortedWith(compareBy({ it.season ?: 0 }, { it.episode ?: 0 })),
        )
        is AnimeLoadResponse -> response.episodes.entries.map { it.key to it.value }
        else -> emptyList()
    }
    return groupedEpisodes.flatMap { (dubStatus, episodes) ->
        episodes.filter { it.data.isNotBlank() }.mapIndexed { index, episode ->
            val episodeNumber = episode.episode ?: (index + 1)
            val displaySeason = (response as? EpisodeResponse)?.seasonNames
                ?.firstOrNull { it.season == episode.season }
                ?.displaySeason
            val identity = episode.episode?.let { "${episode.season}|$it" } ?: saved(episode.data)
            ContentChapter(
                id = cloudstreamStableId("${source.name}|episode|${dubStatus.name}|$identity"),
                title = resolveCloudstreamEpisodeTitle(episode.name, episodeNumber),
                number = episodeNumber.toFloat(),
                volume = displaySeason ?: episode.season ?: 0,
                url = saved(episode.data),
                scanlator = null,
                uploadDate = episode.date ?: 0L,
                branch = dubStatus.takeUnless { it == DubStatus.None }?.name,
                source = source,
                sourceData = CloudstreamMetadataCodec.encodeEpisode(
                    CloudstreamEpisodeMetadata(
                        dubStatus = dubStatus.takeUnless { it == DubStatus.None }?.name,
                        season = episode.season,
                        displaySeason = displaySeason,
                        episode = episode.episode,
                        posterUrl = episode.posterUrl,
                        score = episode.score.toKotoRating(),
                        description = episode.description,
                        runtimeSeconds = episode.runTime,
                        posterHeaders = CloudstreamArtworkHeaders.persistable(response.posterHeaders.orEmpty()),
                    ),
                ),
            )
        }
    }.distinctBy { it.id }
}

sealed interface CloudstreamPlaybackEvent {
    data class Link(
        val page: ContentPage,
        val type: ExtractorLinkType,
        val audioTracks: List<ContentExternalTrack> = emptyList(),
        val videoInterceptor: Interceptor? = null,
    ) : CloudstreamPlaybackEvent
    data class Subtitle(val track: ContentExternalTrack) : CloudstreamPlaybackEvent
}

private fun Map<String, String>.withUserAgent(source: CloudstreamSource): Map<String, String> = toMutableMap().apply {
    val name = keys.firstOrNull { it.equals("User-Agent", ignoreCase = true) } ?: "User-Agent"
    // The library's constant counts as undeclared: plugins copy it into their links.
    val declared = get(name)?.takeIf { it != USER_AGENT }
    put(name, CloudstreamRequestScope.resolveUserAgent(declared, source) ?: USER_AGENT)
}

fun resolveCloudstreamEpisodeTitle(name: String?, episodeNumber: Int): String {
    val title = name?.trim().orEmpty()
    return title.takeIf { it.isNotEmpty() && !isCloudstreamStructuredLocator(it) } ?: "Episode $episodeNumber"
}

fun isCloudstreamStructuredLocator(value: String): Boolean =
    value.trimStart().let { it.startsWith('[') || it.startsWith('{') }

fun shouldResolveCloudstreamPlaybackLocator(value: String, isKnownChapterLocator: Boolean): Boolean =
    isKnownChapterLocator || isCloudstreamStructuredLocator(value)

fun String.isMissingCloudstreamUrl(): Boolean {
    val normalized = trim()
    return normalized.isEmpty() || normalized.equals("null", ignoreCase = true) ||
        normalized.equals("undefined", ignoreCase = true)
}

/** A magnet link or a `.torrent` file URL. */
fun String.isCloudstreamTorrentLocator(): Boolean {
    val locator = trim()
    if (locator.startsWith("magnet:", ignoreCase = true)) return true
    val path = runCatching { URI(locator).path }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: locator.substringBefore('?').substringBefore('#')
    return path.endsWith(".torrent", ignoreCase = true)
}

fun cloudstreamStableId(value: String): Long = value.longHashCode() and Long.MAX_VALUE

private data class CloudstreamMainPageItem(
    val response: SearchResponse,
    val request: MainPageRequest,
    val rowName: String,
    val horizontalImages: Boolean,
)

private data class CloudstreamMainPageResponse(
    val request: MainPageRequest,
    val response: com.lagradost.cloudstream3.HomePageResponse,
    val slot: Int,
)
