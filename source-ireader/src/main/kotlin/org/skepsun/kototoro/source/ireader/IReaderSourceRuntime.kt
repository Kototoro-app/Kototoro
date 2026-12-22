package org.skepsun.kototoro.source.ireader

import ireader.core.source.CatalogSource
import ireader.core.source.HttpSource
import ireader.core.source.Source
import ireader.core.source.model.ChapterInfo
import ireader.core.source.model.Filter
import ireader.core.source.model.ImageUrl
import ireader.core.source.model.MangaInfo
import ireader.core.source.model.PageUrl
import ireader.core.source.model.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.source.SourceChapter
import org.skepsun.kototoro.core.source.SourceChapterContent
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.source.SourceContentImage
import org.skepsun.kototoro.core.source.SourceDescriptor
import org.skepsun.kototoro.core.source.SourceDetailsFetchMode
import org.skepsun.kototoro.core.source.SourceFilter
import org.skepsun.kototoro.core.source.SourceFilterCapabilities
import org.skepsun.kototoro.core.source.SourceFilterOptions
import org.skepsun.kototoro.core.source.SourceInvalidArgumentException
import org.skepsun.kototoro.core.source.SourceOperationUnsupportedException
import org.skepsun.kototoro.core.source.SourcePage
import org.skepsun.kototoro.core.source.SourcePagingMode
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.core.source.SourceRuntime
import java.util.Base64

/**
 * IReader catalogs through the shared source protocol, with the behaviour of Android's `IReaderMangaRepository`:
 * listings for browsing (the first is popular, the second latest), the title filter for search, paginated chapter
 * lists merged by key, and a chapter's text pages as its novel content. Failures propagate (Android logs them and
 * shows an empty list); the protocol reports them to the client.
 */
class IReaderSourceRuntime(private val registry: IReaderJarRegistry) : SourceRuntime {

    fun owns(sourceName: String): Boolean = registry.owns(sourceName)

    override suspend fun getSources(): List<SourceRef> = registry.sources().map { it.source }

    override suspend fun describe(sourceName: String): SourceDescriptor = call(sourceName) { source, info ->
        val catalog = source as? CatalogSource
        val listings = runCatching { catalog?.getListings().orEmpty() }.getOrDefault(emptyList())
        SourceDescriptor(
            source = info.source,
            sortOrders = if (listings.size > 1) setOf("POPULARITY", "UPDATED") else setOf("POPULARITY"),
            defaultSortOrder = "POPULARITY",
            filterCapabilities = SourceFilterCapabilities(
                isMultipleTagsSupported = false,
                isTagsExclusionSupported = false,
                isSearchSupported = catalog != null,
                isSearchWithFiltersSupported = false,
                isYearSupported = false,
                isYearRangeSupported = false,
                isOriginalLocaleSupported = false,
                isAuthorSearchSupported = false,
            ),
            pagingMode = SourcePagingMode.PAGE_INDEX,
            isChapterContentSupported = true,
            homepage = (source as? HttpSource)?.let { runCatching { it.baseUrl }.getOrNull() }?.takeIf { it.startsWith("http") },
        )
    }

    override suspend fun getFilterOptions(sourceName: String): SourceFilterOptions = call(sourceName) { _, _ ->
        SourceFilterOptions(emptySet(), emptyList(), emptySet(), emptySet(), emptySet(), emptySet(), emptySet())
    }

    /** PAGE_INDEX: offset 0 asks the extension for page 1 (IReader pages are 1-based). */
    override suspend fun getList(sourceName: String, offset: Int, order: String?, filter: SourceFilter?) =
        call(sourceName) { source, info ->
            if (offset < 0 || offset == Int.MAX_VALUE) throw SourceInvalidArgumentException()
            val catalog = source as? CatalogSource ?: return@call emptyList()
            val page = offset + 1
            val query = filter?.query?.takeIf { it.isNotBlank() }
            val result = if (query != null) {
                val filters = catalog.getFilters().toMutableList()
                val title = filters.firstOrNull { it is Filter.Title } as? Filter.Title
                    ?: Filter.Title().also { filters.add(0, it) }
                title.value = query
                catalog.getMangaList(filters = filters, page = page)
            } else {
                val listings = catalog.getListings()
                val listing = when (order) {
                    "UPDATED" -> listings.getOrNull(1) ?: listings.firstOrNull()
                    else -> listings.firstOrNull()
                }
                catalog.getMangaList(sort = listing, page = page)
            }
            result.mangas.map { IReaderModelRules.content(it, info.source) }
        }

    override suspend fun getDetails(content: SourceContent, fetchMode: SourceDetailsFetchMode): SourceContent =
        call(content.source.name) { source, info ->
            val request = MangaInfo(key = content.url, title = content.title, cover = content.coverUrl.orEmpty())
            val details = if (fetchMode == SourceDetailsFetchMode.CHAPTERS_REFRESH) null
                else source.getMangaDetails(request, emptyList())
            val chapters = chapters(source, request).mapIndexed { index, chapter ->
                IReaderModelRules.chapter(chapter, index, content.url, info.source)
            }
            if (details == null) content.copy(chapters = chapters)
            else IReaderModelRules.content(details, info.source, content).copy(id = content.id, chapters = chapters)
        }

    override suspend fun getChapterContent(chapter: SourceChapter, nextChapterUrl: String?): SourceChapterContent? =
        call(chapter.source.name) { source, _ ->
            val pages = source.getPageList(ChapterInfo(key = chapter.url, name = chapter.title.orEmpty()), emptyList())
            val parts = mutableListOf<String>()
            val images = mutableListOf<SourceContentImage>()
            for (page in pages) when (page) {
                is Text -> page.text.takeIf(String::isNotBlank)?.let { text ->
                    parts += if (HTML_MARKUP.containsMatchIn(text)) text else "<p>${escapeHtml(text)}</p>"
                }
                is ImageUrl -> page.url.takeIf(String::isNotBlank)?.let { url ->
                    images += SourceContentImage(url)
                    parts += "<img src=\"${escapeHtml(url)}\"/>"
                }
                else -> Unit
            }
            if (parts.isEmpty()) null else SourceChapterContent(parts.joinToString("\n"), images)
        }

    /** Android's page mapping: images and page addresses as pages, text pages as inline HTML documents. */
    override suspend fun getPages(chapter: SourceChapter, nextChapterUrl: String?): List<SourcePage> =
        call(chapter.source.name) { source, info ->
            source.getPageList(ChapterInfo(key = chapter.url, name = chapter.title.orEmpty()), emptyList())
                .mapIndexedNotNull { index, page ->
                    val url = when (page) {
                        is ImageUrl -> page.url
                        is PageUrl -> page.url
                        is Text -> "data:text/html;base64," +
                            Base64.getEncoder().encodeToString("<p>${page.text}</p>".toByteArray(Charsets.UTF_8))
                        else -> return@mapIndexedNotNull null
                    }
                    SourcePage(index.toLong(), url, null, info.source)
                }
        }

    override suspend fun getPageUrl(page: SourcePage): String = page.url

    /** IReader catalogs have no related-works API; clients fall back to a title search. */
    override suspend fun getRelated(content: SourceContent): List<SourceContent> = throw SourceOperationUnsupportedException()

    /** Paginated chapter lists merged by key, as Android's `fetchChapters`; any paging failure retries the plain list. */
    private suspend fun chapters(source: Source, manga: MangaInfo): List<ChapterInfo> {
        val reported = runCatching { source.getChapterPageCount(manga) }.getOrDefault(1).coerceAtLeast(1)
        val paginated = runCatching { source.supportsPaginatedChapters() }.getOrDefault(false)
        if (!paginated && reported <= 1) return source.getChapterList(manga, emptyList())
        return try {
            val byKey = LinkedHashMap<String, ChapterInfo>()
            val first = source.getChapterListPaged(manga, 1, emptyList())
            first.chapters.forEach { byKey.putIfAbsent(it.key, it) }
            for (page in 2..maxOf(first.totalPages, reported, 1)) {
                source.getChapterListPaged(manga, page, emptyList()).chapters.forEach { byKey.putIfAbsent(it.key, it) }
            }
            byKey.values.toList()
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            source.getChapterList(manga, emptyList())
        }
    }

    private suspend fun <T> call(sourceName: String, block: suspend (Source, IReaderSourceInfo) -> T): T =
        withContext(Dispatchers.IO) { registry.withSource(sourceName, block) }

    private companion object {
        val HTML_MARKUP = Regex("<\\s*/?\\s*(p|br|div|span|img|h[1-6]|strong|em|b|i|u|ul|ol|li|blockquote|a|hr|section|article|pre|table|tr|td)\\b[^>]*>", RegexOption.IGNORE_CASE)

        fun escapeHtml(value: String) = buildString(value.length + 16) {
            for (char in value) when (char) {
                '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;")
                '"' -> append("&quot;"); '\'' -> append("&#39;"); else -> append(char)
            }
        }
    }
}
