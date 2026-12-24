package org.skepsun.kototoro.legado.host

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Entities
import org.skepsun.kototoro.core.parser.legado.runtime.LegadoPlanHttpExecutor
import org.skepsun.kototoro.core.javascript.JavaScriptEngine
import org.skepsun.kototoro.core.model.jsonsource.LegadoBookSource
import org.skepsun.kototoro.core.model.jsonsource.LegadoSourceCatalog
import org.skepsun.kototoro.core.model.jsonsource.LegadoStoredSource
import org.skepsun.kototoro.core.source.*
import org.skepsun.kototoro.core.parser.legado.LegadoExploreKinds
import org.skepsun.kototoro.core.parser.legado.LegadoUrlRules
import org.skepsun.kototoro.core.parser.legado.LegadoRequestPlanner
import org.skepsun.kototoro.core.parser.legado.book.BookChapterList
import org.skepsun.kototoro.core.parser.legado.book.BookContent
import org.skepsun.kototoro.core.parser.legado.book.BookInfo
import org.skepsun.kototoro.core.parser.legado.book.BookList
import org.skepsun.kototoro.core.parser.legado.runtime.LegadoHttpExecutor
import org.skepsun.kototoro.core.parser.legado.runtime.LegadoHttpResponse
import org.skepsun.kototoro.core.parser.legado.runtime.LegadoRequestPlan
import org.skepsun.kototoro.core.parser.legado.runtime.LegadoVariableStore
import org.skepsun.kototoro.core.parser.legado.runtime.StandaloneLegadoListRuntime
import org.skepsun.kototoro.core.parser.legado.bridge.StandaloneLegadoRuleRuntimeContext
import org.skepsun.kototoro.parserhost.toParser
import org.skepsun.kototoro.parserhost.toSourceChapter
import org.skepsun.kototoro.parserhost.toSourceContent
import org.skepsun.kototoro.parserhost.toSourcePage
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType

/**
 * The shared Legado book-source parsers as a [SourceRuntime] (`bookSourceType` 0 novels and 2 image sources, as
 * Android runs them). The embedding application supplies the source list and the script, storage and HTTP services;
 * the desktop app and the iOS embedded JVM run it.
 */
class LegadoHostSourceRuntime(
    private val sources: suspend () -> List<LegadoHostSource>,
    private val createEngine: (LegadoHostSource) -> JavaScriptEngine,
    private val createExecutor: (LegadoHostSource) -> LegadoHttpExecutor,
    private val variableStore: LegadoVariableStore? = null,
    /** The title of the single discovery-category tag group, in the host's language. */
    private val categoryGroupTitle: () -> String = { "Categories" },
    /** The jar the sources' requests use; set, cookies from an in-app browser verification can be imported. */
    private val cookieJar: CookieJar? = null,
    /** The agent a browser verification should use when the source names none (clearance is bound to it). */
    private val browserUserAgent: () -> String? = { null },
    /**
     * The session a browser verification of [url] should use, given the agent the source would send. iOS answers with
     * what its Cloudflare interceptor recorded for that site (the request's actual agent), like its parser sources.
     */
    private val verificationSession: (url: String, userAgent: String?) -> SourceBrowserSession =
        { url, agent -> SourceBrowserSession(url, agent) },
    /** Android's `legado_source_store` and `legado_book_store`, when the host exposes source variables and login UI. */
    private val sourcePreferences: SourcePreferences? = null,
    private val bookPreferences: SourcePreferences? = null,
    /**
     * The host's User-Agent and address settings. [createEngine] and [createExecutor] get the source with the agent
     * applied, and apply the address themselves ([LegadoHostScriptPlatform.forSource], [LegadoHostOverrides.client]).
     */
    private val overrides: LegadoHostOverrides? = null,
) : SourceRuntime {

    private fun address(source: LegadoHostSource, url: String): String = overrides?.site(source)?.toSiteUrl(url) ?: url

    /** What the app loads itself (cover, web page) at the source's address; what identifies the work stays its own. */
    private fun SourceContent.at(source: LegadoHostSource): SourceContent = copy(
        publicUrl = address(source, publicUrl),
        coverUrl = coverUrl?.let { address(source, it) },
        largeCoverUrl = largeCoverUrl?.let { address(source, it) },
    )

    override suspend fun getSources(): List<SourceRef> =
        sources().filter { it.config.bookSourceType in RUNNABLE_TYPES }.map { it.ref }

    override suspend fun describe(sourceName: String): SourceDescriptor {
        val source = source(sourceName)
        return SourceDescriptor(
            source = source.ref,
            sortOrders = setOf("RELEVANCE"),
            defaultSortOrder = "RELEVANCE",
            filterCapabilities = SourceFilterCapabilities(
                isMultipleTagsSupported = false,
                isTagsExclusionSupported = false,
                isSearchSupported = !source.config.searchUrl.isNullOrBlank(),
                isSearchWithFiltersSupported = false,
                isYearSupported = false,
                isYearRangeSupported = false,
                isOriginalLocaleSupported = false,
                isAuthorSearchSupported = false,
            ),
            pagingMode = SourcePagingMode.PAGE_INDEX,
            isChapterContentSupported = true,
            homepage = address(source, source.config.bookSourceUrl),
        )
    }

    override suspend fun getFilterOptions(sourceName: String): SourceFilterOptions {
        val source = source(sourceName)
        // Android's `getFilterOptions`: every discovery category becomes one tag of a single exclusive group.
        val tags = withRuntime(source) { runtime, _ -> exploreKinds(source, runtime.createRuntimeContext(page = 1)) }
            .mapNotNull { kind -> kind.url?.takeIf(String::isNotBlank)?.let { SourceTag(kind.title, CATEGORY_PREFIX + it, source.ref) } }
            .toSet()
        val groups = if (tags.isEmpty()) emptyList() else listOf(SourceTagGroup(categoryGroupTitle(), tags))
        return SourceFilterOptions(tags, groups, emptySet(), emptySet(), emptySet(), emptySet(), emptySet())
    }

    override suspend fun getList(sourceName: String, offset: Int, order: String?, filter: SourceFilter?): List<SourceContent> {
        if (offset < 0) throw SourceInvalidArgumentException()
        val source = source(sourceName)
        val query = filter?.query?.trim().orEmpty()
        val category = filter?.tags?.firstOrNull { it.key.startsWith(CATEGORY_PREFIX) }?.key?.removePrefix(CATEGORY_PREFIX)
        return withRuntime(source) { runtime, executor ->
            val key = query.takeIf(String::isNotEmpty)
            val context = runtime.createRuntimeContext(key = key, page = offset + 1)
            // Android's order: a search uses `searchUrl`, browsing the chosen category, else the first one that has a URL.
            val ruleUrl = when {
                query.isNotEmpty() -> source.config.searchUrl
                category != null -> category
                else -> exploreKinds(source, context).firstNotNullOfOrNull { it.url?.takeIf(String::isNotBlank) }
            }
            if (ruleUrl.isNullOrBlank()) return@withRuntime emptyList()
            val webView = if (query.isNotEmpty()) source.config.ruleSearch?.webView else source.config.ruleExplore?.webView
            val plan = requestPlan(source, context, ruleUrl, key, offset + 1, webView == true)
            val response = execute(executor, context, plan)
            BookList.parseWithRuntimeContext(
                response.body, response.url, source.parserSource, source.config, query.isNotEmpty(), context,
            ).map { it.toSourceContent().at(source) }
        }
    }

    override suspend fun getDetails(content: SourceContent, fetchMode: SourceDetailsFetchMode): SourceContent {
        val source = source(content.source.name)
        return withRuntime(source) { runtime, executor ->
            val context = runtime.createRuntimeContext()
            val plan = requestPlan(source, context, content.url, webView = source.config.ruleBookInfo?.webView == true)
            val detailsResponse = execute(executor, context, plan)
            val details = BookInfo.parseWithRuntimeContext(
                content.toParser { source.parserSource }, detailsResponse.body, detailsResponse.url, source.config, context,
            )
            if (details.isWebFile) throw SourceOperationUnsupportedException()
            if (source.config.ruleToc == null) return@withRuntime details.manga.toSourceContent().at(source)
            val tocUrl = details.tocUrl?.takeIf(String::isNotBlank) ?: detailsResponse.url
            val chapters = readToc(source, executor, context, tocUrl, detailsResponse)
            details.manga.toSourceContent().at(source).copy(chapters = chapters)
        }
    }

    override suspend fun getChapterContent(chapter: SourceChapter, nextChapterUrl: String?): SourceChapterContent? {
        val source = source(chapter.source.name)
        if (source.isManga) {
            val pages = getPages(chapter, nextChapterUrl).takeIf { it.isNotEmpty() } ?: return null
            return SourceChapterContent(
                html = pages.joinToString("") { page -> """<p><img src="${Entities.escape(page.url)}"></p>""" },
                images = pages.map { SourceContentImage(it.url, it.headers.orEmpty()) },
            )
        }
        return withRuntime(source) { runtime, executor ->
            val context = runtime.createRuntimeContext()
            context.setChapter(
                org.skepsun.kototoro.core.javascript.ChapterInfo(chapter.url, chapter.title.orEmpty(), chapter.number.toInt()),
            )
            val queue = ArrayDeque<String>().apply { add(chapter.url) }
            val visited = linkedSetOf<String>()
            val contents = mutableListOf<String>()
            while (queue.isNotEmpty()) {
                val url = queue.removeFirst()
                if (!visited.add(url)) continue
                if (nextChapterUrl != null && url.substringBefore(',') == nextChapterUrl.substringBefore(',')) continue
                require(visited.size <= MAX_PAGES) { "Legado content exceeds $MAX_PAGES pages" }
                val response = fetchContent(source, executor, context, url)
                val page = BookContent.parseNovelPageWithRuntimeContext(
                    response.body, response.url, source.parserSource, source.config, context, nextChapterUrl,
                )
                if (page.content.isNotBlank()) contents += page.content
                page.nextPageUrls.forEach { queue.add(LegadoUrlRules.resolveUrl(response.url, it)) }
            }
            val text = BookContent.finalizeNovelChapter(contents, chapter.url, source.config, context, nextChapterUrl)
            text.takeIf(String::isNotBlank)?.let { SourceChapterContent(Entities.escape(it)) }
        }
    }

    override suspend fun getPages(chapter: SourceChapter, nextChapterUrl: String?): List<SourcePage> {
        val source = source(chapter.source.name)
        return withRuntime(source) { runtime, executor ->
            val context = runtime.createRuntimeContext()
            context.setChapter(
                org.skepsun.kototoro.core.javascript.ChapterInfo(chapter.url, chapter.title.orEmpty(), chapter.number.toInt()),
            )
            val queue = ArrayDeque<String>().apply { add(chapter.url) }
            val visited = linkedSetOf<String>()
            val pages = mutableListOf<SourcePage>()
            while (queue.isNotEmpty()) {
                val url = queue.removeFirst()
                if (!visited.add(url)) continue
                if (nextChapterUrl != null && url.substringBefore(',') == nextChapterUrl.substringBefore(',')) continue
                require(visited.size <= MAX_PAGES) { "Legado content exceeds $MAX_PAGES pages" }
                val response = fetchContent(source, executor, context, url)
                val page = BookContent.parseWithRuntimeContext(
                    response.body, response.url, source.parserSource, source.config, context, nextChapterUrl,
                )
                val site = overrides?.site(source)
                page.pages.map { it.toSourcePage() }.mapTo(pages) { image ->
                    if (site == null) image else image.copy(
                        url = site.toSiteUrl(image.url), headers = image.headers?.mapValues { site.toSite(it.value) },
                    )
                }
                require(pages.size <= MAX_IMAGES) { "Legado chapter exceeds $MAX_IMAGES images" }
                page.nextPageUrls.forEach { queue.add(LegadoUrlRules.resolveUrl(response.url, it)) }
            }
            pages
        }
    }

    override suspend fun getPageUrl(page: SourcePage): String = page.url

    override suspend fun getRelated(content: SourceContent): List<SourceContent> = emptyList()

    override suspend fun browserSession(sourceName: String): SourceBrowserSession {
        val source = source(sourceName)
        val agent = LegadoPlanHttpExecutor.parseHeaderJson(source.config.header).entries
            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
        val session = verificationSession(address(source, source.config.bookSourceUrl), agent ?: browserUserAgent())
        // The last challenge may have been met before the agent was chosen.
        return overrides?.userAgent(source)?.let { session.copy(userAgent = it) } ?: session
    }

    override suspend fun importCookies(sourceName: String, url: String, cookies: List<String>): Int {
        val jar = cookieJar ?: throw SourceOperationUnsupportedException()
        source(sourceName)
        val target = url.toHttpUrlOrNull() ?: throw SourceInvalidArgumentException()
        val parsed = cookies.mapNotNull { Cookie.parse(target, it) }
        if (parsed.isNotEmpty()) jar.saveFromResponse(target, parsed)
        return parsed.size
    }

    override suspend fun getPreferences(sourceName: String): SourcePreferenceScreen {
        val source = source(sourceName)
        var engine: JavaScriptEngine? = null
        return try {
            LegadoSourcePreferences.screen(source, sourcePreferences, bookPreferences) { script ->
                val active = engine ?: createEngine(source).also { engine = it }
                val runtime = StandaloneLegadoListRuntime(active, source.config, source.id, variableStore, createExecutor(source))
                val context = runtime.createRuntimeContext()
                runtime.execute(script, context, baseUrl = source.config.bookSourceUrl)
            }.withHostRows(source)
        } catch (timeout: LegadoScriptTimeout) {
            throw IllegalStateException("Legado script timed out", timeout)
        } finally {
            engine?.dispose()
        }
    }

    override suspend fun updatePreference(
        sourceName: String,
        revision: String,
        nodeId: String,
        value: SourcePreferenceValue,
    ): SourcePreferenceUpdate {
        val source = source(sourceName)
        if (overrides != null && SourceHostSettings.owns(nodeId)) {
            val status = overrides.settings.update(source.id, source.config.bookSourceUrl, nodeId, value)
            return SourcePreferenceUpdate(status, getPreferences(sourceName))
        }
        return withRuntime(source) { runtime, _ ->
            val context = runtime.createRuntimeContext()
            LegadoSourcePreferences.update(
                source = source,
                revision = revision,
                nodeId = nodeId,
                value = value,
                sourcePreferences = sourcePreferences,
                bookPreferences = bookPreferences,
                runScript = { script -> runtime.execute(script, context, baseUrl = source.config.bookSourceUrl) },
                evalExpression = { script -> runtime.eval(script, context, baseUrl = source.config.bookSourceUrl) },
            ).let { it.copy(screen = it.screen.withHostRows(source)) }
        }
    }

    /** The host's rows after the source's own, whose login pages open at the source's address. */
    private fun SourcePreferenceScreen.withHostRows(source: LegadoHostSource): SourcePreferenceScreen {
        if (overrides == null) return this
        fun moved(node: SourcePreferenceNode): SourcePreferenceNode = node.copy(
            actionUrl = node.actionUrl?.let { address(source, it) }, children = node.children.map(::moved),
        )
        return copy(nodes = nodes.map(::moved) + overrides.settings.nodes(source.id, source.config.bookSourceUrl))
    }

    private fun exploreKinds(source: LegadoHostSource, context: StandaloneLegadoRuleRuntimeContext) =
        LegadoExploreKinds.parse(source.config.exploreUrl, context, source.config.bookSourceUrl)

    private suspend fun readToc(
        source: LegadoHostSource,
        executor: LegadoHttpExecutor,
        context: StandaloneLegadoRuleRuntimeContext,
        tocUrl: String,
        detailsResponse: LegadoHttpResponse,
    ): List<SourceChapter> {
        val queue = ArrayDeque<String>().apply { add(tocUrl) }
        val visited = linkedSetOf<String>()
        val chapters = linkedMapOf<String, org.skepsun.kototoro.parsers.model.ContentChapter>()
        var reverse = false
        while (queue.isNotEmpty()) {
            val url = queue.removeFirst()
            if (!visited.add(url)) continue
            require(visited.size <= MAX_PAGES) { "Legado table of contents exceeds $MAX_PAGES pages" }
            val response = if (url == detailsResponse.url) detailsResponse
            else fetch(source, executor, context, url, source.config.ruleToc?.webView == true)
            val page = BookChapterList.parseWithRuntimeContext(response.body, response.url, source.parserSource, source.config, context)
            page.chapters.forEach { chapters.putIfAbsent(it.url, it) }
            reverse = reverse || page.shouldReverse
            page.nextPageUrls.forEach { queue.add(LegadoUrlRules.resolveUrl(response.url, it)) }
        }
        val ordered = chapters.values.toList().let { if (reverse) it.reversed() else it }
        return ordered.mapIndexed { index, chapter -> chapter.copy(number = index + 1f).toSourceChapter() }
    }

    private suspend fun fetch(
        source: LegadoHostSource,
        executor: LegadoHttpExecutor,
        context: StandaloneLegadoRuleRuntimeContext,
        url: String,
        webView: Boolean,
    ): LegadoHttpResponse {
        return execute(executor, context, requestPlan(source, context, url, webView = webView))
    }

    private suspend fun fetchContent(
        source: LegadoHostSource,
        executor: LegadoHttpExecutor,
        context: StandaloneLegadoRuleRuntimeContext,
        url: String,
    ): LegadoHttpResponse {
        val rule = source.config.ruleContent
        val webView = isWebViewEnabled(rule?.webView, source, context)
        return execute(executor, context, requestPlan(
            source, context, url, webView = webView, webJs = rule?.webJs,
            webViewDelay = rule?.webViewDelayTime ?: 0,
        ))
    }

    /** Android's `isWebViewEnabled`: literal true/1, or a `<js>`/`@js:` expression that evaluates to true. */
    private suspend fun isWebViewEnabled(
        ruleValue: String?,
        source: LegadoHostSource,
        context: StandaloneLegadoRuleRuntimeContext,
    ): Boolean {
        val value = ruleValue?.trim().orEmpty()
        if (value.isEmpty()) return false
        if (value == "true" || value == "1") return true
        if (value == "false" || value == "0") return false
        val script = when {
            value.startsWith("<js>", ignoreCase = true) -> value.removePrefix("<js>").substringBeforeLast("</js>")
            value.startsWith("@js:", ignoreCase = true) -> value.removePrefix("@js:")
            else -> return false
        }
        return runCatching {
            context.evalJs(script, null, source.config.bookSourceUrl)?.toString() == "true"
        }.getOrDefault(false)
    }

    private fun requestPlan(
        source: LegadoHostSource,
        context: StandaloneLegadoRuleRuntimeContext,
        url: String,
        key: String? = null,
        page: Int = 1,
        webView: Boolean = false,
        webJs: String? = null,
        webViewDelay: Long = 0,
    ): LegadoRequestPlan = LegadoRequestPlanner(
            key = key,
            page = page,
            baseUrl = source.config.bookSourceUrl,
            jsEvaluator = context.asJsEvaluator { source.config.bookSourceUrl },
            enabledCookieJarDefault = source.config.enabledCookieJar != false,
            useWebViewDefault = webView,
            webJsDefault = webJs,
            webViewDelayDefault = webViewDelay,
            defaultHeaders = emptyMap(),
        ).prepare(url).plan

    private suspend fun execute(
        executor: LegadoHttpExecutor,
        context: StandaloneLegadoRuleRuntimeContext,
        plan: LegadoRequestPlan,
    ): LegadoHttpResponse {
        val response = executor.execute(plan)
        return plan.bodyJs?.takeIf(String::isNotBlank)?.let { script ->
            response.copy(body = context.evalJs(script, response.body, response.url).toString())
        } ?: response
    }

    private suspend fun source(name: String): LegadoHostSource =
        sources().firstOrNull { it.id == name && it.config.bookSourceType in RUNNABLE_TYPES }
            ?.let { overrides?.apply(it) ?: it }
            ?: throw SourceUnavailableException(name)

    private suspend fun <T> withRuntime(
        source: LegadoHostSource,
        block: suspend (StandaloneLegadoListRuntime, LegadoHttpExecutor) -> T,
    ): T {
        val engine = createEngine(source)
        return try {
            val executor = createExecutor(source)
            block(StandaloneLegadoListRuntime(engine, source.config, source.id, variableStore, executor), executor)
        } catch (timeout: LegadoScriptTimeout) {
            // An Error on purpose inside Rhino (scripts cannot catch it); callers of a source expect an exception.
            throw IllegalStateException("Legado script timed out", timeout)
        } finally {
            engine.dispose()
        }
    }

    companion object {
        private const val MAX_PAGES = 100
        private const val MAX_IMAGES = 500
        private const val CATEGORY_PREFIX = "category:"
        private val RUNNABLE_TYPES = setOf(0, 2)
        fun owns(name: String): Boolean = name.startsWith("JSON_LEGADO_")

        /** A stored source this runtime can run; null for other Legado kinds or an unreadable document. */
        fun source(stored: LegadoStoredSource): LegadoHostSource? {
            if (!owns(stored.id)) return null
            return LegadoSourceCatalog.config(stored)?.let { LegadoHostSource(stored.id, it) }
        }
    }
}

/** A stored novel book source: its `JSON_LEGADO_` identity and its rules. */
data class LegadoHostSource(val id: String, val config: LegadoBookSource) {
    val isManga: Boolean get() = config.bookSourceType == 2
    val ref: SourceRef get() = SourceRef(id, "", if (isManga) "MANGA" else "NOVEL")
    val parserSource: ContentSource get() = object : ContentSource {
        override val name = id
        override val locale = ""
        override val contentType = if (isManga) ContentType.MANGA else ContentType.NOVEL
    }
}
