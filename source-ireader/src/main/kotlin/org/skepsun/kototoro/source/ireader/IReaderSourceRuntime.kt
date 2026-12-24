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
import org.skepsun.kototoro.core.source.SourceHostSettings
import org.skepsun.kototoro.core.source.SourceInvalidArgumentException
import org.skepsun.kototoro.core.source.SourceOperationUnsupportedException
import org.skepsun.kototoro.core.source.SourcePage
import org.skepsun.kototoro.core.source.SourcePagingMode
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.core.source.SourceRuntime
import org.skepsun.kototoro.core.source.SourceSite
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.skepsun.kototoro.core.source.SourceBrowserSession
import org.skepsun.kototoro.core.source.SourceChallengeException
import org.skepsun.kototoro.core.source.SourceDynamicFilters
import org.skepsun.kototoro.core.source.SourcePreferenceKind
import org.skepsun.kototoro.core.source.SourcePreferenceNode
import org.skepsun.kototoro.core.source.SourcePreferenceScreen
import org.skepsun.kototoro.core.source.SourcePreferenceUpdate
import org.skepsun.kototoro.core.source.SourcePreferenceUpdateStatus
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import org.skepsun.kototoro.core.source.SourceUnavailableException
import java.util.Base64
import kotlin.coroutines.coroutineContext

/**
 * IReader catalogs through the shared source protocol, with the behaviour of Android's `IReaderMangaRepository`:
 * listings for browsing (the first is popular, the second latest), the title filter for search, paginated chapter
 * lists merged by key, and a chapter's text pages as its novel content. Failures propagate (Android logs them and
 * shows an empty list); the protocol reports them to the client.
 */
class IReaderSourceRuntime(
    private val registry: IReaderJarRegistry,
    private val clients: IReaderHttpClients? = null,
    /** The host's own User-Agent and address settings; null leaves them out. */
    private val hostSettings: SourceHostSettings? = null,
) : SourceRuntime {

    private fun baseUrl(source: Source): String =
        (source as? HttpSource)?.let { runCatching { it.baseUrl }.getOrNull() }.orEmpty()

    private suspend fun site(): SourceSite? = coroutineContext[IReaderCallSettings]?.site

    /** What the app loads itself (cover, web page) at the source's address; what identifies the work stays its own. */
    private suspend fun SourceContent.atSite(): SourceContent = site()?.let { site ->
        copy(publicUrl = site.toSiteUrl(publicUrl), coverUrl = coverUrl?.let(site::toSiteUrl))
    } ?: this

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
                isSearchWithFiltersSupported = catalog != null,
                isYearSupported = false,
                isYearRangeSupported = false,
                isOriginalLocaleSupported = false,
                isAuthorSearchSupported = false,
            ),
            pagingMode = SourcePagingMode.PAGE_INDEX,
            isDynamicFilteringSupported = catalog != null,
            isChapterContentSupported = true,
            homepage = baseUrl(source).takeIf { it.startsWith("http") }?.let { site()?.toSiteUrl(it) ?: it },
        )
    }

    override suspend fun getFilterOptions(sourceName: String): SourceFilterOptions = call(sourceName) { _, _ ->
        SourceFilterOptions(emptySet(), emptyList(), emptySet(), emptySet(), emptySet(), emptySet(), emptySet())
    }

    /** Every IReader filter type, and the listings beyond the popular / latest pair the sort orders choose. */
    override suspend fun getDynamicFilters(sourceName: String): SourceDynamicFilters = call(sourceName) { source, info ->
        val catalog = source as? CatalogSource ?: throw SourceOperationUnsupportedException()
        SourceDynamicFilters(info.source, IReaderFilters.nodes(catalog.getListings(), catalog.getFilters()))
    }

    /**
     * IReader's API declares no settings tree: an extension reads the keys it wants through its preference store.
     * Those keys (type and default recorded when it reads them) are the extension's settings, persisted in the same
     * `ireader_<package>` namespace it reads from; an unread extension simply has no rows yet.
     */
    override suspend fun getPreferences(sourceName: String): SourcePreferenceScreen = call(sourceName) { source, info ->
        preferenceScreen(info.source, source, registry.preferences(sourceName))
    }

    override suspend fun updatePreference(
        sourceName: String,
        revision: String,
        nodeId: String,
        value: SourcePreferenceValue,
    ): SourcePreferenceUpdate = call(sourceName) { source, info ->
        if (hostSettings != null && SourceHostSettings.owns(nodeId)) {
            val base = baseUrl(source)
            val status = hostSettings.update(sourceName, base, nodeId, value)
            // A verification met with the old agent, or at the address left behind, is no longer this source's.
            if (status == SourcePreferenceUpdateStatus.ACCEPTED) clients?.challenges?.run {
                clear(base)
                hostSettings.site(sourceName, base)?.let { clear(it.address) }
            }
            return@call SourcePreferenceUpdate(status, preferenceScreen(info.source, source, registry.preferences(sourceName)))
        }
        val store = registry.preferences(sourceName) ?: throw SourceOperationUnsupportedException()
        if (revision != store.revisionId.toString()) throw SourceInvalidArgumentException()
        val key = nodeId.removePrefix(PREFERENCE_PREFIX)
        val declaration = store.declarations().firstOrNull { it.key == key && nodeId.startsWith(PREFERENCE_PREFIX) }
            ?: throw SourceInvalidArgumentException()
        val converted = when (declaration.type) {
            "boolean" -> value as? SourcePreferenceValue.Toggle ?: throw SourceInvalidArgumentException()
            "int" -> SourcePreferenceValue.Integer((value as? SourcePreferenceValue.Text)?.value?.trim()?.toIntOrNull()
                ?: throw SourceInvalidArgumentException())
            "long" -> SourcePreferenceValue.LongInteger((value as? SourcePreferenceValue.Text)?.value?.trim()?.toLongOrNull()
                ?: throw SourceInvalidArgumentException())
            "float" -> SourcePreferenceValue.FloatBits((value as? SourcePreferenceValue.Text)?.value?.trim()?.toFloatOrNull()
                ?.let(java.lang.Float::floatToRawIntBits) ?: throw SourceInvalidArgumentException())
            "stringSet" -> SourcePreferenceValue.TextSet(
                ((value as? SourcePreferenceValue.Text)?.value ?: throw SourceInvalidArgumentException())
                    .split(',').map(String::trim).filter(String::isNotEmpty).toSet(),
            )
            else -> value as? SourcePreferenceValue.Text ?: throw SourceInvalidArgumentException()
        }
        val saved = store.write(key, converted)
        SourcePreferenceUpdate(
            if (saved) SourcePreferenceUpdateStatus.ACCEPTED else SourcePreferenceUpdateStatus.PERSISTENCE_FAILED,
            preferenceScreen(info.source, source, store),
        )
    }

    private fun preferenceScreen(source: SourceRef, live: Source, store: IReaderPreferenceStore?): SourcePreferenceScreen =
        SourcePreferenceScreen(
            source = source,
            revision = store?.revisionId.toString(),
            nodes = store?.declarations()?.map { declaration ->
                val secret = SECRET_KEY.containsMatchIn(declaration.key)
                val current = when (declaration.type) {
                    "boolean" -> SourcePreferenceValue.Toggle(
                        (store.read(declaration.key) as? SourcePreferenceValue.Toggle)?.value
                            ?: declaration.default.toBoolean(),
                    )
                    "int" -> SourcePreferenceValue.Text(
                        ((store.read(declaration.key) as? SourcePreferenceValue.Integer)?.value
                            ?: declaration.default.toIntOrNull())?.toString() ?: declaration.default,
                    )
                    "long" -> SourcePreferenceValue.Text(
                        ((store.read(declaration.key) as? SourcePreferenceValue.LongInteger)?.value
                            ?: declaration.default.toLongOrNull())?.toString() ?: declaration.default,
                    )
                    "float" -> SourcePreferenceValue.Text(
                        ((store.read(declaration.key) as? SourcePreferenceValue.FloatBits)?.bits
                            ?.let(java.lang.Float::intBitsToFloat) ?: declaration.default.toFloatOrNull())?.toString()
                            ?: declaration.default,
                    )
                    "stringSet" -> SourcePreferenceValue.Text(
                        (store.read(declaration.key) as? SourcePreferenceValue.TextSet)?.values?.sorted()?.joinToString(",")
                            ?: declaration.default,
                    )
                    else -> SourcePreferenceValue.Text(
                        (store.read(declaration.key) as? SourcePreferenceValue.Text)?.value ?: declaration.default,
                    )
                }
                val kind = if (declaration.type == "boolean") SourcePreferenceKind.TOGGLE else SourcePreferenceKind.TEXT
                SourcePreferenceNode(
                    id = PREFERENCE_PREFIX + declaration.key,
                    key = declaration.key,
                    title = declaration.key.split('_', '-', '.', ':').filter(String::isNotBlank)
                        .joinToString(" ") { part -> part.replaceFirstChar { it.uppercase() } },
                    summary = declaration.key,
                    kind = kind,
                    enabled = true,
                    visible = true,
                    value = current,
                    defaultValue = if (kind == SourcePreferenceKind.TOGGLE) {
                        SourcePreferenceValue.Toggle(declaration.default.toBoolean())
                    } else {
                        SourcePreferenceValue.Text(declaration.default)
                    },
                    isSecret = secret,
                )
            }.orEmpty() + hostSettings?.nodes(source.name, baseUrl(live)).orEmpty(),
        )

    /**
     * PAGE_INDEX: offset 0 asks the extension for page 1 (IReader pages are 1-based). A query or a changed filter
     * goes through the extension's filter search (the query as its title filter), otherwise a listing is browsed.
     */
    override suspend fun getList(sourceName: String, offset: Int, order: String?, filter: SourceFilter?) =
        call(sourceName, List<SourceContent>::isEmpty) { source, info ->
            if (offset < 0 || offset == Int.MAX_VALUE) throw SourceInvalidArgumentException()
            val catalog = source as? CatalogSource ?: return@call emptyList()
            val page = offset + 1
            val query = filter?.query?.takeIf { it.isNotBlank() }
            val changes = filter?.dynamicFilters.orEmpty()
            val filters = catalog.getFilters().toMutableList()
            val filtered = IReaderFilters.apply(filters, changes)
            val result = if (query != null || filtered) {
                if (query != null) {
                    val title = filters.firstOrNull { it is Filter.Title } as? Filter.Title
                        ?: Filter.Title().also { filters.add(0, it) }
                    title.value = query
                }
                catalog.getMangaList(filters = filters, page = page)
            } else {
                val listings = catalog.getListings()
                val listing = IReaderFilters.listing(changes)?.let { listings.getOrNull(it) } ?: when (order) {
                    "UPDATED" -> listings.getOrNull(1) ?: listings.firstOrNull()
                    else -> listings.firstOrNull()
                }
                catalog.getMangaList(sort = listing, page = page)
            }
            result.mangas.map { IReaderModelRules.content(it, info.source).atSite() }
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
            else IReaderModelRules.content(details, info.source, content).copy(id = content.id, chapters = chapters).atSite()
        }

    /**
     * Text pages as paragraphs and image pages (or images inside a text page's markup) inline, each image listed with
     * the headers the reader loads it with: the site as Referer and the User-Agent of IReader's requests.
     */
    override suspend fun getChapterContent(chapter: SourceChapter, nextChapterUrl: String?): SourceChapterContent? =
        call<SourceChapterContent?>(chapter.source.name, { it == null }) { source, _ ->
            val pages = source.getPageList(ChapterInfo(key = chapter.url, name = chapter.title.orEmpty()), emptyList())
            val site = site()
            val base = baseUrl(source).let { site?.toSiteUrl(it) ?: it }
            val agent = coroutineContext[IReaderCallSettings]?.userAgent ?: clients?.userAgent
            val headers = buildMap {
                if (base.startsWith("http")) put("Referer", base.trimEnd('/') + "/")
                agent?.let { put("User-Agent", it) }
            }
            val parts = mutableListOf<String>()
            val images = LinkedHashMap<String, SourceContentImage>()
            for (page in pages) when (page) {
                is Text -> page.text.takeIf(String::isNotBlank)?.let { site?.toSite(it) ?: it }?.let { text ->
                    if (HTML_MARKUP.containsMatchIn(text)) {
                        parts += text
                        IMAGE_SOURCE.findAll(text).forEach { match ->
                            val url = resolve(base, unescapeHtml(match.groupValues[2]))
                            if (url.startsWith("http")) images.getOrPut(url) { SourceContentImage(url, headers) }
                        }
                    } else {
                        parts += "<p>${escapeHtml(text)}</p>"
                    }
                }
                is ImageUrl -> page.url.takeIf(String::isNotBlank)?.let { resolve(base, site?.toSiteUrl(it) ?: it) }?.let { url ->
                    images.getOrPut(url) { SourceContentImage(url, headers) }
                    parts += "<img src=\"${escapeHtml(url)}\"/>"
                }
                else -> Unit
            }
            if (parts.isEmpty()) null else SourceChapterContent(parts.joinToString("\n"), images.values.toList())
        }

    /** The site, verified with the page and User-Agent a request of this source was actually challenged with. */
    override suspend fun browserSession(sourceName: String): SourceBrowserSession {
        val home = describe(sourceName).homepage ?: throw SourceOperationUnsupportedException()
        val clients = clients ?: return SourceBrowserSession(home)
        return clients.platform.challengeSession(home) ?: clients.challenges.session(home)
            ?: SourceBrowserSession(home, hostSettings?.userAgent(sourceName) ?: clients.userAgent)
    }

    /**
     * Browser cookies (a clearance, a login) into the platform's cookie jar, which every IReader request reads.
     * Session cookies are kept across restarts as the browser keeps them.
     */
    override suspend fun importCookies(sourceName: String, url: String, cookies: List<String>): Int {
        val clients = clients ?: throw SourceOperationUnsupportedException()
        if (!registry.owns(sourceName)) throw SourceUnavailableException(sourceName)
        val httpUrl = url.toHttpUrlOrNull() ?: throw SourceInvalidArgumentException()
        val now = System.currentTimeMillis()
        val parsed = cookies.mapNotNull { Cookie.parse(httpUrl, it) }.map { cookie ->
            if (cookie.persistent) cookie else cookie.newBuilder().expiresAt(now + SESSION_LIFETIME_MILLIS).build()
        }
        clients.okHttp.cookieJar.saveFromResponse(httpUrl, parsed)
        if (parsed.isNotEmpty()) clients.challenges.clear(url)
        return parsed.size
    }

    /** Android's page mapping: images and page addresses as pages, text pages as inline HTML documents. */
    override suspend fun getPages(chapter: SourceChapter, nextChapterUrl: String?): List<SourcePage> =
        call(chapter.source.name) { source, info ->
            source.getPageList(ChapterInfo(key = chapter.url, name = chapter.title.orEmpty()), emptyList())
                .mapIndexedNotNull { index, page ->
                    val url = when (page) {
                        is ImageUrl -> site()?.toSiteUrl(page.url) ?: page.url
                        is PageUrl -> site()?.toSiteUrl(page.url) ?: page.url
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

    /**
     * Runs [block] on the source. When the call fails, or finds nothing ([empty]), after one of its requests met a
     * browser verification, the verification is what the client learns: extensions tend to turn a challenge page
     * into an empty result or a parsing error.
     */
    private suspend fun <T> call(
        sourceName: String,
        empty: (T) -> Boolean = { false },
        block: suspend (Source, IReaderSourceInfo) -> T,
    ): T = withContext(Dispatchers.IO) {
        val challenges = clients?.challenges
        val window = challenges?.begin()
        var sourceHost: String? = null
        try {
            val result = try {
                registry.withSource(sourceName) { source, info ->
                    val base = baseUrl(source)
                    val site = hostSettings?.site(sourceName, base)
                    sourceHost = (site?.address ?: base).toHttpUrlOrNull()?.host
                    val settings = IReaderCallSettings(hostSettings?.userAgent(sourceName), site)
                    settings.use { withContext(settings) { block(source, info) } }
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (IReaderChallenges.challengeIn(error) == null && window != null) {
                    challenges.since(window, sourceHost)?.let {
                        throw SourceChallengeException(it.url).apply { initCause(error) }
                    }
                }
                throw error
            }
            if (empty(result) && window != null) {
                challenges.since(window, sourceHost)?.let { throw SourceChallengeException(it.url) }
            }
            result
        } finally {
            window?.let { challenges.end(it) }
        }
    }

    private companion object {
        const val PREFERENCE_PREFIX = "ext:"
        val SECRET_KEY = Regex("password|passwd|token|cookie|secret|auth|login|api[_-]?key", RegexOption.IGNORE_CASE)

        /** About thirteen months, the longest lifetime browsers grant a cookie. */
        const val SESSION_LIFETIME_MILLIS = 400L * 24 * 60 * 60 * 1000
        val IMAGE_SOURCE = Regex("<img\\b[^>]*?\\bsrc\\s*=\\s*(['\"])(.*?)\\1", RegexOption.IGNORE_CASE)

        fun resolve(base: String, url: String): String = when {
            url.startsWith("//") -> "https:$url"
            url.startsWith("http://") || url.startsWith("https://") || base.isEmpty() -> url
            else -> base.toHttpUrlOrNull()?.resolve(url)?.toString() ?: url
        }

        fun unescapeHtml(value: String) = value.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
            .replace("&lt;", "<").replace("&gt;", ">")

        val HTML_MARKUP = Regex("<\\s*/?\\s*(p|br|div|span|img|h[1-6]|strong|em|b|i|u|ul|ol|li|blockquote|a|hr|section|article|pre|table|tr|td)\\b[^>]*>", RegexOption.IGNORE_CASE)

        fun escapeHtml(value: String) = buildString(value.length + 16) {
            for (char in value) when (char) {
                '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;")
                '"' -> append("&quot;"); '\'' -> append("&#39;"); else -> append(char)
            }
        }
    }
}
