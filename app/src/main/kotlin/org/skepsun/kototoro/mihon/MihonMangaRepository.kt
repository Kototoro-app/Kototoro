package org.skepsun.kototoro.mihon

import androidx.collection.LruCache
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.core.cache.MemoryContentCache
import org.skepsun.kototoro.core.parser.CachingContentRepository
import org.skepsun.kototoro.core.parser.RelatedContentSearchFallback
import org.skepsun.kototoro.core.source.MihonModelRules
import org.skepsun.kototoro.mihon.compat.MihonRequestContext
import org.skepsun.kototoro.mihon.compat.MihonSourceAddressOverride
import org.skepsun.kototoro.mihon.model.MihonMangaSource
import org.skepsun.kototoro.mihon.model.getPublicChapterUrl
import org.skepsun.kototoro.mihon.model.getPublicContentUrl
import org.skepsun.kototoro.mihon.model.toKotoChapter
import org.skepsun.kototoro.mihon.model.toKotoContent
import org.skepsun.kototoro.mihon.model.toKotoPage
import org.skepsun.kototoro.mihon.model.toMihonChapter
import org.skepsun.kototoro.mihon.model.toMihonManga
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentListFilter
import org.skepsun.kototoro.parsers.model.ContentListFilterCapabilities
import org.skepsun.kototoro.parsers.model.ContentListFilterOptions
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.model.SortOrder
import org.skepsun.kototoro.sourcescore.SourceProbeTracker
import okhttp3.Response

/**
 * Repository that adapts a Mihon CatalogueSource to Kototoro's ContentRepository interface.
 */
class MihonMangaRepository(
    override val source: MihonMangaSource,
    cache: MemoryContentCache,
    probes: SourceProbeTracker? = null,
    workScope: CoroutineScope? = null,
) : CachingContentRepository(cache, probes, workScope) {

    companion object {
        private const val TAG = "MihonMangaRepository"
        private const val MANGA_SNAPSHOT_CACHE_SIZE = 100
        private const val CHAPTER_SNAPSHOT_CACHE_SIZE = 500

        private fun extractChapterNumber(name: String): Float {
            // Try Chinese format: 第X话
            val chineseRegex = Regex("""第\s*(\d+(?:\.\d+)?)\s*话""")
            chineseRegex.find(name)?.let {
                return it.groupValues[1].toFloatOrNull() ?: -1f
            }

            // Try English format: Chapter X, Ch. X
            val englishRegex = Regex("""(?:Chapter|Ch\.?)\s*(\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
            englishRegex.find(name)?.let {
                return it.groupValues[1].toFloatOrNull() ?: -1f
            }

            // Try pure number
            val numberRegex = Regex("""(\d+(?:\.\d+)?)""")
            numberRegex.find(name)?.let {
                return it.groupValues[1].toFloatOrNull() ?: -1f
            }

            return -1f
        }
    }

    private var lastOffset = -1
    private var currentPage = 1
    private val mangaSnapshots = LruCache<String, SManga>(MANGA_SNAPSHOT_CACHE_SIZE)
    private val chapterSnapshots = LruCache<String, SChapter>(CHAPTER_SNAPSHOT_CACHE_SIZE)

    val mihonSource = source.catalogueSource

    override fun isProbeEligible(): Boolean =
        mihonSource !is eu.kanade.tachiyomi.source.UnmeteredSource && !MihonSourceAddressOverride.isOverridden(source)

    override val sortOrders: Set<SortOrder> = buildSet {
        add(SortOrder.POPULARITY)
        if (mihonSource.supportsLatest) {
            add(SortOrder.UPDATED)
        }
    }

    override val filterCapabilities: ContentListFilterCapabilities
        get() = ContentListFilterCapabilities(
            isSearchSupported = true,
            isMultipleTagsSupported = true,
            isSearchWithFiltersSupported = true,
        )

    override var defaultSortOrder: SortOrder = SortOrder.POPULARITY

    override suspend fun getList(
        offset: Int,
        order: SortOrder?,
        filter: ContentListFilter?,
    ): List<Content> = withContext(Dispatchers.IO) {
        if (offset == 0) {
            currentPage = 1
        } else if (offset > lastOffset) {
            currentPage++
        }
        lastOffset = offset

        val page = currentPage
        val query = filter?.query

        val hasFilters = filter?.let {
            it.query?.isNotBlank() == true || it.tags.isNotEmpty() || it.tagsExclude.isNotEmpty()
        } ?: false

        val mangasPage = rethrowMihonWrappedExceptions {
            withMihonSourceContext {
                when {
                    hasFilters -> {
                        mihonSource.getSearchManga(page, query ?: "", filter?.toMihonFilterList() ?: FilterList())
                    }
                    order == SortOrder.UPDATED && mihonSource.supportsLatest -> {
                        mihonSource.getLatestUpdates(page)
                    }
                    else -> {
                        mihonSource.getPopularManga(page)
                    }
                }
            }
        }

        mangasPage.mangas.map { sContent ->
            rememberMihonManga(sContent)
            sContent.toKotoContent(
                source = source,
                publicUrl = (mihonSource as? HttpSource)?.getPublicContentUrl(sContent) ?: "",
            )
        }
    }

    override suspend fun getDetailsImpl(manga: Content): Content = withContext(Dispatchers.IO) {
        val (details, chapters, original) = fetchUpdate(manga, fetchDetails = true)

        // Legacy sources may return a partial SManga whose required lateinit fields are unset.
        details.applyDetailFallbacks(original)
        rememberMihonManga(details)

        android.util.Log.d("MihonMangaRepository", "Final details thumbnail: ${try { details.thumbnail_url } catch (e: Exception) { "uninitialized" }}")

        val publicUrl = (mihonSource as? HttpSource)?.getPublicContentUrl(details) ?: ""

        details.toKotoContent(
            source = source,
            chapters = chapters,
            publicUrl = publicUrl,
        ).copy(id = manga.id)
    }

    /** Only the chapter list: the details request is skipped and [manga]'s own details are kept as they are. */
    override val refreshesChaptersAlone: Boolean get() = true

    override suspend fun getChaptersImpl(manga: Content): Content = withContext(Dispatchers.IO) {
        manga.copy(chapters = fetchUpdate(manga, fetchDetails = false).second)
    }

    /** The source's details (the given ones when not [fetchDetails]) and its chapters mapped to Kototoro's. */
    private suspend fun fetchUpdate(
        manga: Content,
        fetchDetails: Boolean,
    ): Triple<SManga, List<ContentChapter>, SManga> {
        val cachedSnapshot = mangaSnapshots[manga.url]?.copy()
        var sContent = cachedSnapshot ?: manga.toMihonManga()

        suspend fun fetchUpdate(target: SManga) = rethrowMihonWrappedExceptions {
            withMihonSourceContext {
                mihonSource.getMangaUpdate(
                    manga = target,
                    chapters = manga.chapters.orEmpty().map(ContentChapter::toMihonChapter),
                    fetchDetails = fetchDetails,
                    fetchChapters = true,
                )
            }
        }

        val update = try {
            fetchUpdate(sContent)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val baseUrl = (mihonSource as? HttpSource)?.baseUrl.orEmpty()
            val strippedUrl = MihonModelRules.mangaUrl(baseUrl, manga.url)
            val strippedResult = if (
                cachedSnapshot == null &&
                strippedUrl != sContent.url &&
                MihonModelRules.isStrippedUrlRetryError(e)
            ) {
                val strippedContent = manga.toMihonManga(stripBaseUrl = true)
                try {
                    fetchUpdate(strippedContent).also { sContent = strippedContent }
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
            if (strippedResult != null) {
                strippedResult
            } else {
                val ioException = when {
                    e is java.io.IOException -> e
                    e.cause is java.io.IOException -> e.cause as java.io.IOException
                    else -> null
                }

                if (ioException != null) {
                    kotlinx.coroutines.delay(500)
                    fetchUpdate(sContent)
                } else {
                    throw e
                }
            }
        }

        val details = update.manga
        val rawChapters = update.chapters

        if (BuildConfig.DEBUG) {
            android.util.Log.d("MihonMangaRepository", "rawChapters count: ${rawChapters.size}, source: ${source.name}")
            rawChapters.take(15).forEachIndexed { idx, ch ->
                android.util.Log.d("MihonMangaRepository", "  raw[$idx]: ${ch.name}")
            }
        }
        // 采用最直观的策略：直接反转原始列表（假设原始是“最新在前”），并依次分配虚拟编号。
        // 这能确保 Page 1 对应 1.0，Page 15 对应 15.0，解决排序识别反向的问题。
        val chapters = rawChapters.asReversed()
            .mapIndexed { index, sChapter ->
                // 如果插件有提供合法的编号则保留，否则使用我们在反转列表中的索引位置。
                val chapterNumber = if (sChapter.chapter_number >= 0) {
                    sChapter.chapter_number
                } else {
                    (index + 1).toFloat()
                }
                sChapter.toKotoChapter(source, chapterNumber, sContent.url).also { chapter ->
                    rememberMihonChapter(chapter.id, chapter.url, sChapter)
                }
            }
            .sortedBy { it.number } // Kototoro 内部列表始终保持升序
            .let { list ->
                if (MihonModelRules.scanlatorBranches(list, ContentChapter::branch, ContentChapter::number)) list
                else list.map { if (it.branch == null) it else it.copy(branch = null) }
            }

        return Triple(details, chapters, sContent)
    }

    suspend fun getChapterBrowserUrl(chapter: ContentChapter): String? {
        val httpSource = mihonSource as? HttpSource ?: return null
        return withContext(Dispatchers.IO) {
            withMihonSourceContext { httpSource.getPublicChapterUrl(mihonChapter(chapter)) }
        }
    }

    private fun mihonChapter(chapter: ContentChapter): SChapter =
        chapterSnapshots[chapterSnapshotKey(chapter.id, chapter.url)]?.snapshot() ?: chapter.toMihonChapter()

    override suspend fun getPagesImpl(chapter: ContentChapter, nextChapterUrl: String?): List<ContentPage> = withContext(Dispatchers.IO) {
        val sChapter = mihonChapter(chapter)
        val pages = rethrowMihonWrappedExceptions {
            withMihonSourceContext {
                mihonSource.getPageList(sChapter)
            }
        }

        pages.map { page ->
            if (mihonSource !is HttpSource) {
                return@map page.toKotoPage(source, sChapter, chapter.id)
            }

            val headers = try {
                if (!page.imageUrl.isNullOrBlank()) {
                    val h = mihonSource.getPageHeaders(page)
                    val map = mutableMapOf<String, String>()
                    for (i in 0 until h.size) {
                        map[h.name(i)] = h.value(i)
                    }
                    map
                } else {
                    emptyMap()
                }
            } catch (e: Exception) {
                emptyMap()
            }

            page.toKotoPage(source, sChapter, chapter.id, headers).let { kotoPage ->
                val index = page.index
                if (page.imageUrl.isNullOrBlank() && page.url.isNotBlank()) {
                    kotoPage.copy(
                        url = "mihon://resolve?page_url=${java.net.URLEncoder.encode(page.url, "UTF-8")}&index=$index"
                    )
                } else if (!page.imageUrl.isNullOrBlank() && page.url.isNotBlank() && page.url != page.imageUrl) {
                    kotoPage.copy(
                        url = "mihon://image?page_url=${java.net.URLEncoder.encode(page.url, "UTF-8")}&image_url=${java.net.URLEncoder.encode(page.imageUrl!!, "UTF-8")}&index=$index"
                    )
                } else {
                    kotoPage
                }
            }
        }
    }

    override suspend fun getPageUrl(page: ContentPage): String = withContext(Dispatchers.IO) {
        val url = page.url

        if (url.startsWith("mihon://")) {
            val uri = android.net.Uri.parse(url)
            if (url.startsWith("mihon://image")) {
                val imageUrl = uri.getQueryParameter("image_url")
                if (!imageUrl.isNullOrBlank()) return@withContext imageUrl
            } else if (url.startsWith("mihon://resolve")) {
                val pageUrl = uri.getQueryParameter("page_url")
                if (!pageUrl.isNullOrBlank()) {
                    val mihonPage = page.toMihonPage(imageUrl = null)
                    val httpSource = mihonSource as? HttpSource
                    if (httpSource != null) {
                        return@withContext rethrowMihonWrappedExceptions {
                            withMihonSourceContext {
                                httpSource.getImageUrl(mihonPage)
                            }
                        }
                    }
                    return@withContext pageUrl
                }
            }
            return@withContext url
        } else {
            url
        }
    }

    override suspend fun getFilterOptions(): ContentListFilterOptions {
        val mihonFilters = try {
            withMihonSourceContext {
                mihonSource.getFilterList()
            }
        } catch (e: Exception) {
            FilterList()
        }

        return MihonFilterMapper.mapOptions(mihonFilters, source)
    }

    private fun ContentListFilter.toMihonFilterList(): FilterList {
        val mihonFilters = try {
            MihonRequestContext.withSourceBlocking(source) {
                mihonSource.getFilterList()
            }
        } catch (e: Exception) {
            return FilterList()
        }

        MihonFilterMapper.updateMihonFilters(mihonFilters, this)
        return mihonFilters
    }

    override fun getRequestHeaders(): Map<String, String> {
        val httpSource = mihonSource as? HttpSource ?: return emptyMap()
        val headers = httpSource.headers
        val map = mutableMapOf<String, String>()
        for (i in 0 until headers.size) {
            map[headers.name(i)] = headers.value(i)
        }
        return map
    }

    override fun getImageClient(): okhttp3.OkHttpClient? {
        return (mihonSource as? HttpSource)?.client
    }

    override fun createPageRequest(pageUrl: String, page: ContentPage): okhttp3.Request {
        if (pageUrl.isBlank()) return super.createPageRequest(pageUrl, page)
        val httpSource = mihonSource as? HttpSource ?: return super.createPageRequest(pageUrl, page)
        val sPage = page.toMihonPage(pageUrl)
        return httpSource.imageRequest(sPage)
    }

    override fun createCoverRequest(imageUrl: String): okhttp3.Request {
        val httpSource = mihonSource as? HttpSource ?: return super.createCoverRequest(imageUrl)
        val request = try {
            val sPage = eu.kanade.tachiyomi.source.model.Page(0, imageUrl = imageUrl)
            httpSource.imageRequest(sPage)
        } catch (e: Throwable) {
            // Fallback for sources that assume Page is always a chapter page (e.g. DM5 crashes on missing 'cid')
            return super.createCoverRequest(imageUrl)
        }
        val referer = org.skepsun.kototoro.core.source.MihonModelRules.coverReferer(imageUrl, request.header("Referer"))
        if (referer != null) return request.newBuilder().header("Referer", referer).build()
        return request
    }

    override suspend fun fetchPageResponse(pageUrl: String, page: ContentPage): Response? {
        val httpSource = mihonSource as? HttpSource ?: return null
        val mihonPage = page.toMihonPage(pageUrl)
        android.util.Log.d(
            TAG,
            "fetchPageResponse: source=${source.name}, pageId=${page.id}, pageUrl=$pageUrl, mihonPage.url=${mihonPage.url}, mihonPage.imageUrl=${mihonPage.imageUrl}",
        )
        return rethrowMihonWrappedExceptions {
            withMihonSourceContext {
                httpSource.getImage(mihonPage).also { response ->
                    android.util.Log.d(
                        TAG,
                        "fetchPageResponse result: source=${source.name}, code=${response.code}, finalUrl=${response.request.url}, server=${response.header("server")}, cf-ray=${response.header("cf-ray")}, cf-mitigated=${response.header("cf-mitigated")}",
                    )
                }
            }
        }
    }

    private fun ContentPage.toMihonPage(imageUrl: String?): Page {
        var pIndex = id.toInt()
        var pUrl = url
        var pImageUrl = imageUrl

        if (url.startsWith("mihon://")) {
            val uri = android.net.Uri.parse(url)
            // Wrapped pages retain the extension's index separately from the chapter-scoped cache ID.
            pIndex = uri.getQueryParameter("index")?.toIntOrNull() ?: 0
            val pageUrl = uri.getQueryParameter("page_url")
            if (!pageUrl.isNullOrBlank()) {
                pUrl = pageUrl
            }
            if (url.startsWith("mihon://image")) {
                val originalImageUrl = uri.getQueryParameter("image_url")
                if (!originalImageUrl.isNullOrBlank()) {
                    pImageUrl = originalImageUrl
                }
            }
        }

        return Page(
            index = pIndex,
            url = pUrl,
            imageUrl = pImageUrl,
        )
    }

    private inline fun <T> rethrowMihonWrappedExceptions(block: () -> T): T {
        try {
            return block()
        } catch (e: RuntimeException) {
            throw unwrapMihonFailure(e)
        } catch (e: java.io.IOException) {
            throw unwrapMihonFailure(e)
        }
    }

    private suspend fun <T> withMihonSourceContext(block: suspend () -> T): T {
        return MihonRequestContext.withSource(source, block)
    }

    private fun rememberMihonManga(manga: SManga) {
        val url = manga.readMihonField("") { url }.takeIf(String::isNotBlank) ?: return
        mangaSnapshots.put(url, manga.snapshot(url))
    }

    private fun SManga.applyDetailFallbacks(original: SManga) {
        val originalUrl = original.readMihonField("") { url }
        url = originalUrl

        if (readMihonField("") { title }.isBlank()) {
            title = original.readMihonField("Unknown") { title }.ifBlank { "Unknown" }
        }

        val detailsThumbnail = readMihonField<String?>(null) { thumbnail_url }
        val originalThumbnail = original.readMihonField<String?>(null) { thumbnail_url }
        if (
            (detailsThumbnail.isNullOrBlank() || detailsThumbnail == originalUrl) &&
            !originalThumbnail.isNullOrBlank()
        ) {
            android.util.Log.d(
                TAG,
                "Detail thumb is invalid/missing, falling back to search thumb: $originalThumbnail",
            )
            thumbnail_url = originalThumbnail
        }

        val detailsMemo = readMihonField(JsonObject(emptyMap())) { memo }
        if (detailsMemo.isEmpty()) {
            val originalMemo = original.readMihonField(JsonObject(emptyMap())) { memo }
            if (originalMemo.isNotEmpty()) {
                memo = originalMemo
            }
        }
    }

    private fun SManga.snapshot(url: String): SManga = SManga.create().also { snapshot ->
        snapshot.url = url
        snapshot.title = readMihonField("") { title }
        snapshot.artist = readMihonField<String?>(null) { artist }
        snapshot.author = readMihonField<String?>(null) { author }
        snapshot.description = readMihonField<String?>(null) { description }
        snapshot.genre = readMihonField<String?>(null) { genre }
        snapshot.status = readMihonField(SManga.UNKNOWN) { status }
        snapshot.thumbnail_url = readMihonField<String?>(null) { thumbnail_url }
        snapshot.update_strategy = readMihonField(UpdateStrategy.ALWAYS_UPDATE) { update_strategy }
        snapshot.initialized = readMihonField(false) { initialized }

        copyCompatibleMihonField { snapshot.genres = genres }
        copyCompatibleMihonField { snapshot.altTitles = altTitles }
        copyCompatibleMihonField { snapshot.banner = banner }
        copyCompatibleMihonField { snapshot.contentRating = contentRating }
        copyCompatibleMihonField { snapshot.score = score }
        copyCompatibleMihonField { snapshot.readingMode = readingMode }
        copyCompatibleMihonField { snapshot.memo = memo }
    }

    private inline fun <T> SManga.readMihonField(defaultValue: T, getter: SManga.() -> T): T {
        return try {
            getter()
        } catch (_: UninitializedPropertyAccessException) {
            defaultValue
        } catch (_: AbstractMethodError) {
            defaultValue
        } catch (_: NoSuchMethodError) {
            defaultValue
        }
    }

    private inline fun copyCompatibleMihonField(copy: () -> Unit) {
        try {
            copy()
        } catch (_: UninitializedPropertyAccessException) {
            // Partial legacy model; the snapshot keeps its default value.
        } catch (_: AbstractMethodError) {
            // Extension was compiled against an older source API.
        } catch (_: NoSuchMethodError) {
            // Extension was compiled against an older source API.
        }
    }

    private fun rememberMihonChapter(chapterId: Long, chapterUrl: String, chapter: SChapter) {
        chapterSnapshots.put(chapterSnapshotKey(chapterId, chapterUrl), chapter.snapshot())
    }

    private fun chapterSnapshotKey(chapterId: Long, chapterUrl: String): String = "$chapterId|$chapterUrl"

    private fun SChapter.snapshot(): SChapter = SChapter.create().also { it.copyFrom(this) }

    override suspend fun getRelatedContentImpl(seed: Content): List<Content> {
        if (mihonSource.supportsRelatedMangas && !mihonSource.disableRelatedMangas) {
            val manga = mangaSnapshots[seed.url]?.copy() ?: seed.toMihonManga()
            val related = rethrowMihonWrappedExceptions {
                withMihonSourceContext {
                    mihonSource.fetchRelatedMangaList(manga)
                }
            }

            return related.map { relatedManga ->
                rememberMihonManga(relatedManga)
                relatedManga.toKotoContent(
                    source = source,
                    publicUrl = (mihonSource as? HttpSource)?.getPublicContentUrl(relatedManga) ?: "",
                )
            }
        }

        if (mihonSource.disableRelatedMangasBySearch) return emptyList()

        return RelatedContentSearchFallback.find(seed) { query ->
            getList(
                offset = 0,
                order = defaultSortOrder,
                filter = ContentListFilter(query = query),
            )
        }
    }
}
