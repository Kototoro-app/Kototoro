package org.skepsun.kototoro.lnreader

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.skepsun.kototoro.core.source.SourceBrowserSession
import org.skepsun.kototoro.core.source.SourceChallengeException
import org.skepsun.kototoro.core.source.SourceChapter
import org.skepsun.kototoro.core.source.SourceChapterContent
import org.skepsun.kototoro.core.source.SourceContent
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
import org.skepsun.kototoro.core.source.SourcePreferenceScreen
import org.skepsun.kototoro.core.source.SourcePreferenceUpdate
import org.skepsun.kototoro.core.source.SourcePreferenceUpdateStatus
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.core.source.SourceRuntime
import org.skepsun.kototoro.core.source.SourceSite
import org.skepsun.kototoro.core.source.SourceTag
import org.skepsun.kototoro.core.source.SourceTagGroup
import org.skepsun.kototoro.core.source.SourceUnavailableException
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** An installed plugin as stored in `json_sources` (type LNREADER): [id] is its `JSON_LNREADER_` source name. */
data class LNReaderInstalledPlugin(val id: String, val name: String, val code: String, val iconUrl: String? = null) {
    val metadata: LNReaderPluginMetadata by lazy {
        LNReaderPluginMetadata.extractFromCode(code, id) ?: LNReaderPluginMetadata(id = id, name = name)
    }
}

/**
 * LNReader plugins as a [SourceRuntime], with the behaviour of Android's `LNReaderContentRepository`: list offsets
 * are page indexes (1-based for the plugin), each operation runs in a fresh plugin context, details page through
 * `parsePage` when `parseNovel` returns no chapters, and chapters come back as HTML text.
 */
class LNReaderSourceRuntime(
    private val engines: () -> LNReaderJsEngine,
    private val http: LNReaderHttp,
    private val storage: LNReaderStorage,
    private val plugins: suspend () -> List<LNReaderInstalledPlugin>,
    private val crypto: LNReaderCrypto? = null,
    private val log: (level: String, message: String) -> Unit = { _, _ -> },
    /** Where the plugins' cookies live, one partition per plugin; browser verifications import into it ([importCookies]). */
    private val cookies: LNReaderCookieJar = InMemoryLNReaderCookieJar(),
    /** `fetchViaWebview`; without one, plugins take their fallback path. */
    private val web: LNReaderWebView? = null,
    /** How long one plugin call (or loading the plugin) may run before it fails. */
    private val callTimeoutMillis: Long = 30_000L,
) : SourceRuntime {
    /** Per source, the last challenged request (URL and User-Agent), which the browser verification repeats. */
    private val challenges = HashMap<String, SourceBrowserSession>()
    private val filterCache = HashMap<String, SourceFilterOptions>()
    private val imageHeaders = HashMap<String, Map<String, String>>()
    private val cacheMutex = Mutex()
    private val chapterHtml = LinkedHashMap<String, String>()
    private val hostSettings = lnReaderHostSettings(storage)

    private fun site(plugin: LNReaderInstalledPlugin): SourceSite? = hostSettings.site(plugin.id, plugin.metadata.site)

    override suspend fun getSources(): List<SourceRef> = plugins().map { SourceRef(it.id, "", LNReaderIds.CONTENT_TYPE) }

    override suspend fun describe(sourceName: String): SourceDescriptor {
        val plugin = plugin(sourceName)
        return SourceDescriptor(
            source = ref(plugin.id),
            sortOrders = setOf(ORDER_POPULARITY, ORDER_NEWEST),
            defaultSortOrder = ORDER_POPULARITY,
            filterCapabilities = SourceFilterCapabilities(
                isMultipleTagsSupported = true,
                isTagsExclusionSupported = false,
                isSearchSupported = true,
                isSearchWithFiltersSupported = false,
                isYearSupported = false,
                isYearRangeSupported = false,
                isOriginalLocaleSupported = false,
                isAuthorSearchSupported = false,
            ),
            pagingMode = SourcePagingMode.PAGE_INDEX,
            isChapterContentSupported = true,
            homepage = homepage(plugin),
        )
    }

    /** Forget cached filters, image headers and chapter text, e.g. after plugins were installed or removed. */
    suspend fun invalidate() = cacheMutex.withLock {
        filterCache.clear()
        imageHeaders.clear()
        chapterHtml.clear()
    }

    override suspend fun getFilterOptions(sourceName: String): SourceFilterOptions {
        cacheMutex.withLock { filterCache[sourceName] }?.let { return it }
        val ref = ref(sourceName)
        val filters = try {
            withContext(sourceName) { it.getFilters() }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            emptyList()
        }
        val groups = filters.map { filter ->
            SourceTagGroup(
                title = filter.label,
                tags = filter.options.mapTo(linkedSetOf()) { SourceTag(it.label, "${filter.key}::${it.value}", ref) },
                isExclusive = filter.type.equals("picker", ignoreCase = true),
            )
        }.filter { it.tags.isNotEmpty() }
        val options = SourceFilterOptions(
            availableTags = groups.flatMapTo(linkedSetOf()) { it.tags },
            tagGroups = groups,
            availableStates = emptySet(),
            availableContentRating = emptySet(),
            availableContentTypes = emptySet(),
            availableDemographics = emptySet(),
            availableLocales = emptySet(),
        )
        cacheMutex.withLock { filterCache[sourceName] = options }
        return options
    }

    override suspend fun getList(sourceName: String, offset: Int, order: String?, filter: SourceFilter?): List<SourceContent> {
        if (offset < 0) throw SourceInvalidArgumentException()
        val page = offset + 1
        val selected = filter?.tags?.associate { tag ->
            val parts = tag.key.split("::", limit = 2)
            if (parts.size == 2) parts[0] to parts[1] else tag.key to tag.key
        }?.takeIf { it.isNotEmpty() }
        val query = filter?.query
        return operation(sourceName, "getList") { context, plugin ->
            val items = if (!query.isNullOrBlank()) {
                context.searchNovels(query, page)
            } else {
                context.popularNovels(page, selected, showLatestNovels = order == ORDER_NEWEST)
            }
            val site = site(plugin)
            items.map { it.toContent(plugin).at(site) }
        }
    }

    override suspend fun getDetails(content: SourceContent, fetchMode: SourceDetailsFetchMode): SourceContent {
        val sourceName = content.source.name
        val plugin = plugin(sourceName)
        val site = site(plugin)
        val candidatePaths = buildList {
            content.url.takeIf { it.isNotBlank() }?.substringBefore(LNReaderIds.CHAPTER_SEPARATOR)?.let(::add)
            content.publicUrl.takeIf { it.isNotBlank() }?.substringBefore(LNReaderIds.CHAPTER_SEPARATOR)
                ?.let { pluginPathOf(plugin, site?.toOriginal(it) ?: it) }?.takeUnless { it in this }?.let(::add)
        }.distinct()
        if (candidatePaths.isEmpty()) return content

        var lastError: Exception? = null
        for (novelPath in candidatePaths) {
            try {
                return operation(sourceName, "getDetails") { context, _ -> details(context, plugin, content, novelPath) }
                    .at(site)
            } catch (error: CancellationException) {
                throw error
            } catch (error: SourceChallengeException) {
                throw error
            } catch (error: Exception) {
                lastError = error
                log("warn", "getDetails failed for $sourceName at $novelPath: ${error.message}")
            }
        }
        if (!content.chapters.isNullOrEmpty()) {
            return content.copy(
                url = candidatePaths.first(),
                publicUrl = publicUrlFor(plugin, content.publicUrl.ifBlank { candidatePaths.first() }),
            ).at(site)
        }
        throw lastError ?: IllegalStateException("No valid LNReader detail path")
    }

    private suspend fun details(
        context: LNReaderPluginContext,
        plugin: LNReaderInstalledPlugin,
        content: SourceContent,
        novelPath: String,
    ): SourceContent {
        val details = context.parseNovel(novelPath)
        var chapters = details.chapters
        if (chapters.isEmpty() && details.totalPages > 0) {
            val all = mutableListOf<LNReaderChapter>()
            pages@ for (page in 1..details.totalPages) {
                var retries = 0
                while (true) {
                    try {
                        all += context.parsePage(novelPath, page)
                        break
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: SourceChallengeException) {
                        throw error
                    } catch (error: Exception) {
                        retries++
                        if (retries >= 3) break@pages
                        delay(1000L * retries)
                    }
                }
                if (page < details.totalPages) delay(300L)
            }
            chapters = all
        }
        val ref = ref(plugin.id)
        val path = details.path.ifBlank { novelPath }
        return content.copy(
            title = details.name.ifBlank { content.title },
            coverUrl = details.cover.ifBlank { null } ?: content.coverUrl,
            largeCoverUrl = details.cover.ifBlank { null } ?: content.largeCoverUrl,
            description = describe(details).ifBlank { null } ?: content.description,
            tags = if (details.genres.isNotEmpty()) details.genres.mapTo(linkedSetOf()) { SourceTag(it, it, ref) } else content.tags,
            authors = setOfNotNull(details.author.takeIf { it.isNotBlank() }, details.artist.takeIf { it.isNotBlank() })
                .ifEmpty { content.authors },
            url = path,
            publicUrl = details.publicUrl ?: publicUrlFor(plugin, path),
            rating = details.rating ?: content.rating,
            chapters = chapters.mapIndexed { index, chapter ->
                SourceChapter(
                    id = LNReaderIds.chapterId(chapter.path, index),
                    title = chapter.name.ifBlank { chapter.chapterNumber?.let { "Chapter $it" } ?: "Chapter ${index + 1}" },
                    number = (index + 1).toFloat(),
                    volume = 0,
                    url = LNReaderIds.chapterUrl(path, chapter.path),
                    scanlator = null,
                    uploadDate = 0,
                    branch = null,
                    source = ref,
                )
            },
        )
    }

    @OptIn(ExperimentalEncodingApi::class)
    override suspend fun getPages(chapter: SourceChapter, nextChapterUrl: String?): List<SourcePage> {
        val html = chapterHtml(chapter)
        if (html.isBlank()) return emptyList()
        return listOf(
            SourcePage(
                id = chapter.id,
                url = "data:text/html;base64," + Base64.encode(html.encodeToByteArray()),
                preview = null,
                source = ref(chapter.source.name),
            ),
        )
    }

    override suspend fun getPageUrl(page: SourcePage): String = page.url

    override suspend fun getChapterContent(chapter: SourceChapter, nextChapterUrl: String?): SourceChapterContent? {
        val html = chapterHtml(chapter)
        return if (html.isBlank()) null else SourceChapterContent(html = html)
    }

    override suspend fun getRelated(content: SourceContent): List<SourceContent> {
        val query = content.title.trim().takeIf(String::isNotEmpty) ?: return emptyList()
        return try {
            getList(content.source.name, 0, ORDER_POPULARITY, SourceFilter(query = query)).filter { it.id != content.id }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Headers the plugin asks for when its images load (`imageRequestInit.headers`), once it has been loaded. */
    suspend fun imageHeaders(sourceName: String): Map<String, String> {
        val headers = cacheMutex.withLock { imageHeaders[sourceName] }.orEmpty()
        val site = site(plugin(sourceName)) ?: return headers
        return headers.mapValues { site.toSite(it.value) }
    }

    /** The plugin's own `pluginSettings`, if it has any, and the host's User-Agent and address rows. */
    override suspend fun getPreferences(sourceName: String): SourcePreferenceScreen {
        val plugin = plugin(sourceName)
        return screen(plugin, withContext(sourceName) { it.getPluginSettings() })
    }

    private fun screen(plugin: LNReaderInstalledPlugin, settings: List<LNReaderPluginSetting>) = SourcePreferenceScreen(
        ref(plugin.id), revisionOf(plugin),
        LNReaderSettings.nodes(storage, plugin.id, settings) + hostSettings.nodes(plugin.id, plugin.metadata.site),
    )

    override suspend fun updatePreference(
        sourceName: String, revision: String, nodeId: String, value: SourcePreferenceValue,
    ): SourcePreferenceUpdate {
        val plugin = plugin(sourceName)
        val settings = withContext(sourceName) { it.getPluginSettings() }
        val before = screen(plugin, settings)
        val node = before.nodes.firstOrNull { it.id == nodeId }
        if (revision != before.revision || node == null) return SourcePreferenceUpdate(SourcePreferenceUpdateStatus.REJECTED, before)
        if (SourceHostSettings.owns(nodeId)) {
            val status = hostSettings.update(plugin.id, plugin.metadata.site, nodeId, value)
            // What was fetched, or challenged, at the old address or with the old agent.
            if (status == SourcePreferenceUpdateStatus.ACCEPTED) cacheMutex.withLock {
                filterCache.remove(plugin.id)
                challenges.remove(plugin.id)
                chapterHtml.keys.removeAll { it.startsWith(plugin.id + "\u0000") }
            }
            return SourcePreferenceUpdate(status, screen(plugin, settings))
        }
        val written = runCatching { LNReaderSettings.write(storage, plugin.id, node, value) }
        return when {
            written.isFailure -> SourcePreferenceUpdate(SourcePreferenceUpdateStatus.PERSISTENCE_FAILED, before)
            written.getOrThrow() -> SourcePreferenceUpdate(SourcePreferenceUpdateStatus.ACCEPTED, screen(plugin, settings))
            else -> SourcePreferenceUpdate(SourcePreferenceUpdateStatus.REJECTED, before)
        }
    }

    /** Settings are declared by the plugin's code, so a new version of it is a new revision. */
    private fun revisionOf(plugin: LNReaderInstalledPlugin) = "lnreader:" + plugin.code.hashCode().toUInt().toString(16)

    /**
     * The challenged page (or the plugin's site) and the User-Agent the plugin's requests carry: the clearance a
     * browser obtains only holds for that User-Agent.
     */
    override suspend fun browserSession(sourceName: String): SourceBrowserSession {
        cacheMutex.withLock { challenges[sourceName] }?.let { return it }
        val site = homepage(plugin(sourceName)) ?: throw SourceOperationUnsupportedException()
        return SourceBrowserSession(site, userAgent(sourceName))
    }

    private fun userAgent(sourceName: String): String? = hostSettings.userAgent(sourceName) ?: http.userAgent

    /** The plugin's site, at the address the user moved it to. */
    private fun homepage(plugin: LNReaderInstalledPlugin): String? =
        plugin.metadata.site.takeIf { it.startsWith("http", ignoreCase = true) }?.let { site(plugin)?.toSiteUrl(it) ?: it }

    /** What the app loads itself (cover, web page) at [site]; what identifies the work stays the plugin's. */
    private fun SourceContent.at(site: SourceSite?): SourceContent = if (site == null) this else copy(
        publicUrl = site.toSiteUrl(publicUrl),
        coverUrl = coverUrl?.let(site::toSiteUrl),
        largeCoverUrl = largeCoverUrl?.let(site::toSiteUrl),
    )

    /**
     * The cookies [sourceName]'s requests to [url] carry, as `Set-Cookie` lines: all an isolated browser verification
     * for that plugin starts with, so no other plugin's or web view's cookies take part in it.
     */
    suspend fun exportCookies(sourceName: String, url: String): List<String> =
        cacheMutex.withLock { cookies.forPlugin(sourceName).export(url) }

    /**
     * Starts an isolated browser verification of [sourceName] at [url]: the plugin's own cookies to seed the browser
     * with, and the partition generation they came from. Its result goes back through [importCookies] with this
     * verification, so a plugin uninstalled (and maybe reinstalled) while the browser was open never receives it.
     */
    suspend fun beginBrowserVerification(sourceName: String, url: String): LNReaderBrowserVerification =
        cacheMutex.withLock {
            val jar = cookies.forPlugin(sourceName)
            LNReaderBrowserVerification(sourceName, jar.generation, jar.export(url), jar)
        }

    /**
     * Stores the cookies of [verification]'s browser for [url] in the partition generation it started in; once that
     * plugin's cookies were cleared since, nothing is kept and 0 comes back.
     */
    suspend fun importCookies(verification: LNReaderBrowserVerification, url: String, cookies: List<String>): Int =
        cacheMutex.withLock { verification.jar.import(url, cookies) }

    /** Stores browser cookies for [url] with that plugin's own; its later requests to that site send them. */
    override suspend fun importCookies(sourceName: String, url: String, cookies: List<String>): Int =
        cacheMutex.withLock { this.cookies.forPlugin(sourceName).import(url, cookies) }

    private suspend fun chapterHtml(chapter: SourceChapter): String {
        val key = chapter.source.name + "\u0000" + chapter.url
        cacheMutex.withLock { chapterHtml[key] }?.let { return it }
        val html = operation(chapter.source.name, "getChapterContent") { context, plugin ->
            val html = context.parseChapter(LNReaderIds.chapterPath(chapter.url))
            // The reader loads its images itself.
            site(plugin)?.toSite(html) ?: html
        }
        if (html.isNotBlank()) cacheMutex.withLock {
            chapterHtml.remove(key)
            chapterHtml[key] = html
            while (chapterHtml.size > CHAPTER_CACHE_SIZE) chapterHtml.remove(chapterHtml.keys.first())
        }
        return html
    }

    private suspend fun <T> withContext(sourceName: String, block: suspend (LNReaderPluginContext) -> T): T {
        val plugin = plugin(sourceName)
        val jar = cacheMutex.withLock { cookies.forPlugin(plugin.id) }
        val context = LNReaderPluginContext.load(
            engines(), plugin.code, plugin.id, http, storage, crypto, jar, log,
            web?.withCookies(jar)?.let { view -> site(plugin)?.let { LNReaderSiteWebView(view, it) } ?: view },
            callTimeoutMillis, userAgent(plugin.id), site(plugin),
        )
        try {
            if (cacheMutex.withLock { sourceName !in imageHeaders }) {
                val headers = context.getImageRequestHeaders()
                cacheMutex.withLock { imageHeaders[sourceName] = headers }
            }
            return block(context)
        } catch (error: SourceChallengeException) {
            context.challengedRequest?.let { (url, userAgent) ->
                // A page the browser can open: the plugin's site when it was challenged, else the challenged origin
                // (the request itself may be a POST or an API address that never loads as a page).
                val site = homepage(plugin).orEmpty()
                val origin = SourceChallengeException.originOf(url)
                val page = if (origin != null && SourceChallengeException.originOf(site) == origin) site else origin?.let { "$it/" }
                if (page != null) cacheMutex.withLock {
                    challenges[sourceName] = SourceBrowserSession(page, userAgent ?: userAgent(sourceName))
                }
            }
            throw error
        } finally {
            context.close()
        }
    }

    private suspend fun <T> operation(
        sourceName: String,
        name: String,
        block: suspend (LNReaderPluginContext, LNReaderInstalledPlugin) -> T,
    ): T {
        val plugin = plugin(sourceName)
        return try {
            withContext(sourceName) { block(it, plugin) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: SourceChallengeException) {
            throw error
        } catch (error: Exception) {
            log("error", "$name failed for $sourceName: ${error.message}")
            throw LNReaderJsException("LNReader JS Error in ${plugin.name}: ${error.message}", error)
        }
    }

    private suspend fun plugin(sourceName: String): LNReaderInstalledPlugin =
        plugins().firstOrNull { it.id == sourceName } ?: throw SourceUnavailableException(sourceName)

    private fun ref(sourceName: String) = SourceRef(sourceName, "", LNReaderIds.CONTENT_TYPE)

    private fun LNReaderNovelItem.toContent(plugin: LNReaderInstalledPlugin) = SourceContent(
        id = LNReaderIds.contentId(path),
        title = name,
        altTitles = emptySet(),
        url = path,
        publicUrl = publicUrl?.takeIf { it.isNotBlank() } ?: publicUrlFor(plugin, path),
        rating = 0f,
        contentRating = null,
        coverUrl = cover.ifBlank { null },
        tags = emptySet(),
        state = null,
        authors = emptySet(),
        source = ref(plugin.id),
    )

    companion object {
        const val ORDER_POPULARITY = "POPULARITY"
        const val ORDER_NEWEST = "NEWEST"
        private const val CHAPTER_CACHE_SIZE = 8

        fun owns(sourceName: String): Boolean = LNReaderIds.owns(sourceName)

        /** Summary followed by the plugin's extra stats (`info`), one `Label: value` per line. */
        internal fun describe(details: LNReaderNovelDetails): String {
            if (details.info.isEmpty()) return details.summary
            val stats = details.info.joinToString("\n") { (label, value) -> "$label: $value" }
            return if (details.summary.isBlank()) stats else details.summary + "\n\n" + stats
        }

        /** Plugins hand back site-relative paths; only http URLs can be opened in a browser. */
        internal fun publicUrlFor(plugin: LNReaderInstalledPlugin, path: String): String {
            if (path.startsWith("http://", ignoreCase = true) || path.startsWith("https://", ignoreCase = true)) return path
            val site = plugin.metadata.site.trim()
            if (!site.startsWith("http", ignoreCase = true) || path.isBlank()) return path
            return site.trimEnd('/') + "/" + path.trimStart('/')
        }

        /** Inverse of [publicUrlFor]: the path form the plugin expects. */
        internal fun pluginPathOf(plugin: LNReaderInstalledPlugin, url: String): String {
            val site = plugin.metadata.site.trim().trimEnd('/')
            return if (site.isNotEmpty() && url.startsWith("$site/", ignoreCase = true)) url.substring(site.length + 1) else url
        }
    }
}

/**
 * One isolated browser verification of an LNReader plugin ([LNReaderSourceRuntime.beginBrowserVerification]): the
 * cookies it starts with and the cookie partition generation it belongs to, whose jar its result is written through.
 */
class LNReaderBrowserVerification internal constructor(
    val sourceName: String,
    val generation: Long,
    val cookies: List<String>,
    internal val jar: LNReaderCookieJar,
)
