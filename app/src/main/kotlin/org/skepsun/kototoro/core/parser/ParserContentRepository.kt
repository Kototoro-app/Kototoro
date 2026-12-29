package org.skepsun.kototoro.core.parser

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Interceptor
import okhttp3.Response
import org.skepsun.kototoro.core.cache.MemoryContentCache
import org.skepsun.kototoro.core.exceptions.CloudFlareProtectedException
import org.skepsun.kototoro.core.exceptions.InteractiveActionRequiredException
import org.skepsun.kototoro.core.exceptions.ProxyConfigException
import org.skepsun.kototoro.core.prefs.SourceSettings
import org.skepsun.kototoro.core.util.ext.findCloudFlareException
import org.skepsun.kototoro.parsers.ContentParser
import org.skepsun.kototoro.parsers.DirectListPageProvider
import org.skepsun.kototoro.parsers.CategorizedFavoritesProvider
import org.skepsun.kototoro.parsers.FavoritesProvider
import org.skepsun.kototoro.parsers.FavoritesSyncProvider
import org.skepsun.kototoro.parsers.ContentParserAuthProvider
import org.skepsun.kototoro.parsers.config.ConfigKey
import org.skepsun.kototoro.parsers.exception.AuthRequiredException
import org.skepsun.kototoro.parsers.model.Favicons
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentListFilter
import org.skepsun.kototoro.parsers.model.ContentListFilterCapabilities
import org.skepsun.kototoro.parsers.model.ContentListFilterOptions
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.SortOrder
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.sourcescore.SourceProbeTracker
import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome
import kotlinx.coroutines.CoroutineScope
import java.util.concurrent.atomic.AtomicInteger

class ParserContentRepository(
    private val parser: ContentParser,
    private val mirrorSwitcher: MirrorSwitcher,
    cache: MemoryContentCache,
    probes: SourceProbeTracker? = null,
    workScope: CoroutineScope? = null,
) : CachingContentRepository(cache, probes, workScope), Interceptor {

    @Volatile
    private var filterOptionsCache: ContentListFilterOptions? = null
    private val filterOptionsMutex = Mutex()

    override val source: ContentSource
        get() = parser.source

    override val sortOrders: Set<SortOrder>
        get() = parser.availableSortOrders

    override val filterCapabilities: ContentListFilterCapabilities
        get() = parser.filterCapabilities

    override var defaultSortOrder: SortOrder
        get() = getConfig().defaultSortOrder ?: sortOrders.first()
        set(value) {
            getConfig().defaultSortOrder = value
        }

    var domain: String
        get() = parser.domain
        set(value) {
            if (value !in domains || domain !in domains) foreignMoves.incrementAndGet()
            getConfig()[parser.configKeyDomain] = value
        }

    private val foreignMoves = AtomicInteger()

    override val addressMoves: Int
        get() = foreignMoves.get()

    val domains: Array<out String>
        get() = parser.configKeyDomain.presetValues

    override fun isProbeEligible(): Boolean = domain in domains

    override fun mayRequireLogin(): Boolean = getAuthProvider() != null

    override fun intercept(chain: Interceptor.Chain): Response = parser.intercept(chain)

    override suspend fun getList(offset: Int, order: SortOrder?, filter: ContentListFilter?): List<Content> {
        return withMirrors {
            parser.getList(offset, order ?: defaultSortOrder, filter ?: ContentListFilter.EMPTY)
        }
    }

    val supportsDirectListPages: Boolean
        get() = parser is DirectListPageProvider

    suspend fun getDirectListPage(page: Int, order: SortOrder, filter: ContentListFilter): List<Content> {
        require(page >= 1)
        val provider = parser as DirectListPageProvider
        return withMirrors { provider.getListPage(page, order, filter) }
    }

    override suspend fun getPagesImpl(
        chapter: ContentChapter,
        nextChapterUrl: String?
    ): List<ContentPage> = withMirrors {
        parser.getPages(chapter)
    }

    override suspend fun getPageUrl(page: ContentPage): String = withMirrors {
        parser.getPageUrl(page).also { result ->
            check(result.isNotEmpty()) { "Page url is empty" }
        }
    }

    override suspend fun getChapterContent(chapter: ContentChapter, nextChapterUrl: String?): org.skepsun.kototoro.parsers.model.NovelChapterContent? {
        return runCatchingCancellable {
            measureContent(
                success = { content: org.skepsun.kototoro.parsers.model.NovelChapterContent? ->
                    when {
                        content == null -> null
                        content.html.isBlank() && content.images.isEmpty() -> SourceProbeOutcome.EMPTY
                        else -> SourceProbeOutcome.OK
                    }
                },
            ) {
                runCatchingCancellable {
                    withMirrors { parser.getChapterContent(chapter) ?: throw NullChapterContent() }
                }.getOrElse { if (it is NullChapterContent) null else throw it }
            }
        }.getOrNull()
    }

    private class NullChapterContent : RuntimeException()

    override suspend fun getFilterOptions(): ContentListFilterOptions {
        filterOptionsCache?.let { return it }
        return filterOptionsMutex.withLock {
            filterOptionsCache?.let { return it }
            withMirrors {
                parser.getFilterOptions()
            }.also { filterOptionsCache = it }
        }
    }

    override fun invalidateFilterOptions() {
        filterOptionsCache = null
    }

    suspend fun getFavicons(): Favicons = withMirrors {
        parser.getFavicons()
    }

    override suspend fun getRelatedContentImpl(seed: Content): List<Content> = parser.getRelatedContent(seed)

    override suspend fun getDetailsImpl(manga: Content): Content = withMirrors {
        parser.getDetails(manga)
    }

    fun getAuthProvider(): ContentParserAuthProvider? = parser.authorizationProvider

    override fun getRequestHeaders(): Map<String, String> {
        val headers = parser.getRequestHeaders()
        val map = mutableMapOf<String, String>()
        for (i in 0 until headers.size) {
            map[headers.name(i)] = headers.value(i)
        }
        if (map["Referer"] == null) {
            val idn = java.net.IDN.toASCII(parser.domain)
            map["Referer"] = "https://$idn/"
        }
        return map
    }

    override fun createPageRequest(pageUrl: String, page: ContentPage): okhttp3.Request {
        return org.skepsun.kototoro.reader.domain.PageLoader.createPageRequest(pageUrl, page)
    }

    fun favoritesProvider(): FavoritesProvider? =
        resolveFavoritesProvider(parser)

    fun favoritesSyncProvider(): FavoritesSyncProvider? =
        resolveFavoritesSyncProvider(parser)

    fun categorizedFavoritesProvider(): CategorizedFavoritesProvider? =
        resolveCategorizedFavoritesProvider(parser)

    private fun allFields(clazz: Class<*>): Sequence<java.lang.reflect.Field> = sequence {
        var current: Class<*>? = clazz
        while (current != null && current != Any::class.java) {
            current.declaredFields.forEach { yield(it) }
            current = current.superclass
        }
    }

    private fun resolveFavoritesProvider(p: ContentParser, visited: MutableSet<Any> = mutableSetOf()): FavoritesProvider? {
        if (p in visited) return null
        visited += p
        if (p is FavoritesProvider) return p
        // 尝试通过反射抓取包装器中的字段
        for (field in allFields(p.javaClass)) {
            field.isAccessible = true
            val value = runCatching { field.get(p) }.getOrNull() ?: continue
            if (value is FavoritesProvider) return value
            if (value is ContentParser) {
                resolveFavoritesProvider(value, visited)?.let { return it }
            }
        }
        return null
    }

    private fun resolveFavoritesSyncProvider(p: ContentParser, visited: MutableSet<Any> = mutableSetOf()): FavoritesSyncProvider? {
        if (p in visited) return null
        visited += p
        if (p is FavoritesSyncProvider) return p
        for (field in allFields(p.javaClass)) {
            field.isAccessible = true
            val value = runCatching { field.get(p) }.getOrNull() ?: continue
            if (value is FavoritesSyncProvider) return value
            if (value is ContentParser) {
                resolveFavoritesSyncProvider(value, visited)?.let { return it }
            }
        }
        return null
    }

    private fun resolveCategorizedFavoritesProvider(p: ContentParser, visited: MutableSet<Any> = mutableSetOf()): CategorizedFavoritesProvider? {
        if (p in visited) return null
        visited += p
        if (p is CategorizedFavoritesProvider) return p
        for (field in allFields(p.javaClass)) {
            field.isAccessible = true
            val value = runCatching { field.get(p) }.getOrNull() ?: continue
            if (value is CategorizedFavoritesProvider) return value
            if (value is ContentParser) {
                resolveCategorizedFavoritesProvider(value, visited)?.let { return it }
            }
        }
        return null
    }

    override suspend fun getConfigKeys(): List<ConfigKey<*>> = ArrayList<ConfigKey<*>>().also {
        parser.onCreateConfig(it)
    }

    fun getAvailableMirrors(): List<String> {
        return parser.configKeyDomain.presetValues.toList()
    }

    override fun isSlowdownEnabled(): Boolean {
        return getConfig().isSlowdownEnabled
    }

    fun getConfig() = parser.config as SourceSettings

    private suspend fun <T : Any> withMirrors(block: suspend () -> T): T {
        if (!mirrorSwitcher.isEnabled) {
            return block()
        }
        val initialResult = runCatchingCancellable { block() }
        if (initialResult.isValidResult()) {
            return initialResult.getOrThrow()
        }
        val newResult = mirrorSwitcher.trySwitchMirror(this, block)
        return newResult ?: initialResult.getOrThrow()
    }

    private fun Result<Any>.isValidResult() = fold(
        onSuccess = {
            when (it) {
                is Collection<*> -> it.isNotEmpty()
                else -> true
            }
        },
        onFailure = {
            when {
                it.findCloudFlareException() is CloudFlareProtectedException -> true
                it.cause is AuthRequiredException ||
                    it.cause is InteractiveActionRequiredException ||
                it.cause is ProxyConfigException -> true

                else -> false
            }
        },
    )
}
