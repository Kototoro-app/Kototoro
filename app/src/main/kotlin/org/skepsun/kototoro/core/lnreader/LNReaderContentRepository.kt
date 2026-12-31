package org.skepsun.kototoro.core.lnreader

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.skepsun.kototoro.core.exceptions.CloudFlareProtectedException
import org.skepsun.kototoro.core.exceptions.InteractiveActionRequiredException
import org.skepsun.kototoro.core.jsonsource.JsonContentSource
import org.skepsun.kototoro.core.network.CommonHeaders
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.parser.RelatedContentSearchFallback
import org.skepsun.kototoro.core.util.MultiMutex
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.lnreader.LNReaderPluginContext
import org.skepsun.kototoro.lnreader.LNReaderResourceLimitException
import org.skepsun.kototoro.lnreader.LNReaderChapterCatalogueException
import org.skepsun.kototoro.lnreader.collectLNReaderChapterPages
import org.skepsun.kototoro.core.source.SourceRateLimitException
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentListFilter
import org.skepsun.kototoro.parsers.model.ContentListFilterCapabilities
import org.skepsun.kototoro.parsers.model.ContentListFilterOptions
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.NovelChapterContent
import org.skepsun.kototoro.parsers.model.SortOrder
import java.util.EnumSet

/**
 * ContentRepository implementation for LNReader JS plugins.
 *
 * Maps [LNReaderPluginContext] output → Kototoro's Content/ContentChapter/ContentPage models.
 * Each content operation creates a fresh QuickJS context (matches IReader pattern of
 * one engine per operation for isolation/memory safety).
 */
class LNReaderContentRepository(
    override val source: ContentSource,
    private val appContext: Context,
    private val httpClient: OkHttpClient
) : ContentRepository {

    companion object {
        private const val TAG = "LNReaderContentRepo"
        private const val CHAPTER_SEPARATOR = "|||"

        /** `imageRequestInit.headers` per plugin, learnt the first time its context is created. */
        private val imageHeadersCache = java.util.concurrent.ConcurrentHashMap<String, Map<String, String>>()

        /**
         * The web page of a chapter. LNReader chapter urls are `novelPath|||chapterPath` (both relative to the
         * plugin's site), so the site is whatever [publicUrl] has in front of the novel path.
         */
        fun chapterBrowserUrl(publicUrl: String, chapterUrl: String): String? {
            if (!chapterUrl.contains(CHAPTER_SEPARATOR)) return null
            val novelPath = chapterUrl.substringBefore(CHAPTER_SEPARATOR)
            val chapterPath = chapterUrl.substringAfter(CHAPTER_SEPARATOR)
            if (chapterPath.startsWith("http", ignoreCase = true)) return chapterPath
            val trimmedNovel = novelPath.trimStart('/')
            if (trimmedNovel.isEmpty() || !publicUrl.endsWith(trimmedNovel, ignoreCase = true)) return null
            val site = publicUrl.dropLast(trimmedNovel.length).trimEnd('/')
            if (!site.startsWith("http", ignoreCase = true)) return null
            return site + "/" + chapterPath.trimStart('/')
        }
    }

    private val jsContent: String
        get() = (source as? JsonContentSource)?.entity?.config ?: ""

    private val pluginId: String
        get() = (source as? JsonContentSource)?.entity?.id ?: source.name

    // Private host preference, separate from plugin storage and the synced/backup source configuration.
    private val realCheerioMarker: java.io.File by lazy {
        val key = java.security.MessageDigest.getInstance("SHA-256")
            .digest(pluginId.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        java.io.File(appContext.noBackupFilesDir, "lnreader_real_cheerio/$key")
    }
    fun usesRealCheerio(): Boolean = realCheerioMarker.isFile
    fun setUseRealCheerio(enabled: Boolean) {
        if (enabled) {
            realCheerioMarker.parentFile?.mkdirs()
            check(realCheerioMarker.createNewFile() || realCheerioMarker.isFile)
        } else if (realCheerioMarker.exists()) {
            check(realCheerioMarker.delete())
        }
    }

    private fun runtimeKey(real: Boolean): String = "$pluginId:$real"

    /**
     * Headers the plugin asks for when its images are loaded (`imageRequestInit.headers`, typically a `Referer`).
     * They are known once the plugin has been loaded, which every list/search/details call does first, so covers and
     * chapter images requested afterwards carry them.
     */
    override fun getRequestHeaders(): Map<String, String> = imageHeadersCache[runtimeKey(usesRealCheerio())].orEmpty()

    /** Key under which this plugin's `@libs/storage` values (and its settings) are persisted. */
    val storageId: String get() = pluginId

    /** The plugin's declared `pluginSettings`, empty when it has none or cannot be loaded. */
    suspend fun getPluginSettings(): List<LNReaderPluginSetting> =
        runCatchingCancellable { executeInPluginContext { it.getPluginSettings() } }
            .onFailure { LNReaderResourceLimitException.find(it)?.let { error -> throw error } }
            .getOrDefault(emptyList())

    /** The plugin's own `site` (e.g. `https://sakuranovel.id/`), read from its source; blank if it declares none. */
    private val siteUrl: String by lazy {
        runCatching { LNReaderPluginMetadata.extractFromCode(jsContent, pluginId)?.site }
            .getOrNull()
            .orEmpty()
            .trim()
    }

    /** Summary followed by the plugin's extra stats (`info`), one `Label: value` per line. */
    private fun describe(details: LNReaderNovelDetails): String {
        if (details.info.isEmpty()) return details.summary
        val stats = details.info.joinToString("\n") { (label, value) -> "$label: $value" }
        return if (details.summary.isBlank()) stats else details.summary + "\n\n" + stats
    }

    /** Plugins hand back site-relative paths; the details page can only offer "open in browser" for http URLs. */
    private fun publicUrlFor(path: String): String {
        if (path.startsWith("http://", ignoreCase = true) || path.startsWith("https://", ignoreCase = true)) return path
        val site = siteUrl
        if (!site.startsWith("http", ignoreCase = true) || path.isBlank()) return path
        return site.trimEnd('/') + "/" + path.trimStart('/')
    }

    /** Inverse of [publicUrlFor]: the path form the plugin expects. */
    private fun pluginPathOf(url: String): String {
        val site = siteUrl.trimEnd('/')
        return if (site.isNotEmpty() && url.startsWith("$site/", ignoreCase = true)) {
            url.substring(site.length + 1)
        } else {
            url
        }
    }

    override val sortOrders: Set<SortOrder> = EnumSet.of(SortOrder.POPULARITY, SortOrder.NEWEST)
    override var defaultSortOrder: SortOrder = SortOrder.POPULARITY

    override val filterCapabilities: ContentListFilterCapabilities = ContentListFilterCapabilities(
        isSearchSupported = true,
        isMultipleTagsSupported = true,
    )

    private var cachedFilterOptions: Pair<Boolean, ContentListFilterOptions>? = null
    private val chapterHtmlMutex = MultiMutex<String>()
    private val chapterHtmlCache = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
            return size > 8
        }
    }

    override val listPagingMode: ContentRepository.ListPagingMode
        get() = ContentRepository.ListPagingMode.PAGE_INDEX

    // ==================== Content Operations ====================

    override suspend fun getList(offset: Int, order: SortOrder?, filter: ContentListFilter?): List<Content> {
        val page = offset + 1 // LNReader uses 1-based pages

        val selectedFilters = filter?.tags?.associate { tag ->
            val parts = tag.key.split("::", limit = 2)
            if (parts.size == 2) parts[0] to parts[1] else tag.key to tag.key
        }?.takeIf { it.isNotEmpty() }

        return try {
            val query = filter?.query
            if (!query.isNullOrBlank()) {
                // Search mode
                executeInPluginContext(LNReaderOperation.LIST) { bridge ->
                    bridge.searchNovels(query, page).map { it.toContent() }
                }
            } else {
                // Browse mode
                executeInPluginContext(LNReaderOperation.LIST) { bridge ->
                    bridge.popularNovels(
                        page,
                        selectedFilters,
                        showLatestNovels = (order ?: defaultSortOrder) == SortOrder.NEWEST,
                    ).map { it.toContent() }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LNReaderResourceLimitException.find(e)?.let { throw it }
            lnReaderVerificationOf(e)?.let { throw it }
            Log.e(TAG, "getList failed for ${source.name}", e)
            throw Exception("LNReader JS Error in ${source.name}: ${e.message}", e)
        }
    }

    override suspend fun getDetails(manga: Content): Content {
        val candidatePaths = buildList {
            manga.url
                .takeIf { it.isNotBlank() }
                ?.substringBefore(CHAPTER_SEPARATOR)
                ?.let(::add)
            manga.publicUrl
                .takeIf { it.isNotBlank() }
                ?.substringBefore(CHAPTER_SEPARATOR)
                ?.let(::pluginPathOf)
                ?.takeUnless { it in this }
                ?.let(::add)
        }.distinct()
        if (candidatePaths.isEmpty()) return manga

        return try {
            var lastError: Exception? = null
            candidatePaths.firstNotNullOfOrNull { novelPath ->
                runCatching {
                    executeInPluginContext(LNReaderOperation.DETAILS) { bridge ->
                        val details = bridge.parseNovel(novelPath)
                        val finalizedChapters = collectLNReaderChapterPages(
                            details, { Log.d(TAG, it) }, ::rethrowLNReaderFatal,
                        ) { page -> bridge.parsePage(novelPath, page) }

                        manga.copy(
                            title = details.name.ifBlank { manga.title },
                            coverUrl = details.cover.ifBlank { manga.coverUrl },
                            largeCoverUrl = details.cover.ifBlank { manga.largeCoverUrl },
                            description = describe(details).ifBlank { manga.description },
                            tags = if (details.genres.isNotEmpty()) {
                                details.genres.map { org.skepsun.kototoro.parsers.model.ContentTag(it, it, source) }.toSet()
                            } else manga.tags,
                            authors = setOfNotNull(details.author.takeIf { it.isNotBlank() }, details.artist.takeIf { it.isNotBlank() })
                                .ifEmpty { manga.authors },
                            url = details.path.ifBlank { novelPath },
                            publicUrl = details.publicUrl ?: publicUrlFor(details.path.ifBlank { novelPath }),
                            rating = details.rating ?: manga.rating,
                            chapters = finalizedChapters.map { (index, ch) ->
                                ContentChapter(
                                    id = (ch.path.hashCode().toLong() and 0x7FFFFFFF) + index,
                                    title = ch.name.ifBlank { ch.chapterNumber?.let { "Chapter $it" } ?: "Chapter ${index + 1}" },
                                    number = (index + 1).toFloat(),
                                    volume = 0,
                                    url = "${details.path.ifBlank { novelPath }}${CHAPTER_SEPARATOR}${ch.path}",
                                    scanlator = null,
                                    uploadDate = 0,
                                    branch = null,
                                    source = source,
                                )
                            }
                        )
                    }
                }.onFailure { error ->
                    // A challenge or cancellation is not a bad path: another path or the cached chapters cannot help.
                    rethrowLNReaderFatal(error)
                    SourceRateLimitException.find(error)?.let { throw it }
                    LNReaderChapterCatalogueException.find(error)?.let { throw it }
                    if (error is Exception) {
                        lastError = error
                        Log.w(TAG, "getDetails retry with alternate path failed for ${source.name}: path=$novelPath", error)
                    }
                }.getOrNull()
            } ?: run {
                val cachedChapters = manga.chapters
                if (!cachedChapters.isNullOrEmpty()) {
                    Log.d(TAG, "getDetails fallback to cached chapters for ${source.name} after parse failure")
                    manga.copy(
                        url = candidatePaths.first(),
                        publicUrl = publicUrlFor(manga.publicUrl.ifBlank { candidatePaths.first() }),
                    )
                } else {
                    throw (lastError ?: IllegalStateException("No valid LNReader detail path"))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LNReaderResourceLimitException.find(e)?.let { throw it }
            lnReaderVerificationOf(e)?.let { throw it }
            SourceRateLimitException.find(e)?.let { throw it }
            LNReaderChapterCatalogueException.find(e)?.let { throw it }
            Log.e(TAG, "getDetails failed for ${source.name}", e)
            throw Exception("LNReader JS Error: ${e.message}", e)
        }
    }

    override suspend fun getPages(chapter: ContentChapter, nextChapterUrl: String?): List<ContentPage> {
        // LNReader chapters return HTML text, not page images
        // We create a single "page" containing the HTML content
        return try {
            val htmlContent = loadChapterHtml(chapter)
            if (htmlContent.isNotBlank()) {
                val encoded = android.util.Base64.encodeToString(
                    htmlContent.toByteArray(Charsets.UTF_8),
                    android.util.Base64.NO_WRAP
                )
                listOf(
                    ContentPage(
                        id = chapter.id,
                        url = "data:text/html;base64,$encoded",
                        preview = null,
                        source = source
                    )
                )
            } else {
                emptyList()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LNReaderResourceLimitException.find(e)?.let { throw it }
            lnReaderVerificationOf(e)?.let { throw it }
            Log.e(TAG, "getPages failed for ${source.name}", e)
            throw Exception("LNReader JS Error: ${e.message}", e)
        }
    }

    /**
     * Get chapter content as novel HTML.
     * This is the key method for novel reading — returns HTML text.
     */
    override suspend fun getChapterContent(chapter: ContentChapter, nextChapterUrl: String?): NovelChapterContent? {
        return try {
            val htmlContent = loadChapterHtml(chapter)
            if (htmlContent.isNotBlank()) {
                NovelChapterContent(
                    html = htmlContent,
                    images = emptyList(),
                )
            } else {
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LNReaderResourceLimitException.find(e)?.let { throw it }
            lnReaderVerificationOf(e)?.let { throw it }
            Log.e(TAG, "getChapterContent failed for ${source.name}", e)
            throw Exception("LNReader JS Error: ${e.message}", e)
        }
    }

    override suspend fun getPageUrl(page: ContentPage): String = page.url

    override suspend fun getFilterOptions(): ContentListFilterOptions {
        val real = usesRealCheerio()
        cachedFilterOptions?.takeIf { it.first == real }?.let { return it.second }

        return try {
            executeInPluginContext(real = real) { bridge ->
                val lnFilters = bridge.getFilters()
                val tagGroups = lnFilters.map { lnFilter ->
                    org.skepsun.kototoro.parsers.model.ContentTagGroup(
                        title = lnFilter.label,
                        tags = lnFilter.options.map { opt ->
                            org.skepsun.kototoro.parsers.model.ContentTag(
                                title = opt.label,
                                key = "${lnFilter.key}::${opt.value}",
                                source = source
                            )
                        }.toSet()
                    )
                }
                ContentListFilterOptions(tagGroups = tagGroups).also { cachedFilterOptions = real to it }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LNReaderResourceLimitException.find(e)?.let { throw it }
            Log.w(TAG, "Failed to get filters: ${e.message}")
            ContentListFilterOptions()
        }
    }

    override fun invalidateFilterOptions() {
        cachedFilterOptions = null
    }

    override suspend fun getRelated(seed: Content): List<Content> {
        return RelatedContentSearchFallback.find(seed) { query ->
            getList(
                offset = 0,
                order = defaultSortOrder,
                filter = ContentListFilter(query = query),
            )
        }
    }

    // ==================== Internal ====================

    /**
     * Execute a block within a fresh plugin context.
     * Creates QuickJS engine → loads plugin → runs block → disposes.
     */
    private suspend fun <T> executeInPluginContext(
        operation: LNReaderOperation = LNReaderOperation.DECLARATION,
        real: Boolean = usesRealCheerio(),
        block: suspend (LNReaderPluginContext) -> T,
    ): T = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val lease = LNReaderOperationAdmission.acquire(appContext, real, operation)
        var engine: QuickJsLNReaderEngine? = null
        try {
            val budget = lease.budget
            val activeEngine = QuickJsLNReaderEngine(budget)
            engine = activeEngine
            // Real mode is selected once at admission; there is no automatic legacy fallback on any error.
            val bridge = LNReaderPluginContext.load(
                engine = activeEngine,
                jsCode = jsContent,
                pluginId = pluginId,
                http = OkHttpLNReaderHttp(httpClient, source, budget),
                storage = AndroidLNReaderStorage(appContext),
                crypto = JceLNReaderCrypto,
                log = ::log,
                resourceBudget = budget,
            )
            try {
                val key = runtimeKey(real)
                if (!imageHeadersCache.containsKey(key)) {
                    imageHeadersCache[key] = bridge.getImageRequestHeaders()
                }
                block(bridge)
            } finally {
                if (budget != null) bridge.closeAndJoin() else bridge.close()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            rethrowLNReaderFatal(e)
            Log.e(TAG, "executeInPluginContext failed for ${source.name}", e)
            throw Exception("LNReader JS Error in ${source.name}: ${e.message}", e)
        } finally {
            // QuickJS close waits for native execution to end; staged fetch jobs also joined above.
            // If teardown unexpectedly fails, fail closed for this process instead of admitting overlap.
            val closing = engine
            if (closing != null && !closing.closedSuccessfully) {
                runCatching { closing.close() }.onFailure { Log.e(TAG, "LNReader engine teardown failed", it) }
            }
            if (closing == null || closing.closedSuccessfully) lease.close()
            else Log.e(TAG, "LNReader admission retained because native teardown was not confirmed")
        }
    }

    private fun log(level: String, message: String) {
        when (level) {
            "error" -> Log.e(TAG, "[$pluginId] $message")
            "warn" -> Log.w(TAG, "[$pluginId] $message")
            else -> Log.d(TAG, "[$pluginId] $message")
        }
    }

    private suspend fun loadChapterHtml(chapter: ContentChapter): String {
        val real = usesRealCheerio()
        val cacheKey = "$real:${chapter.url}"
        synchronized(chapterHtmlCache) {
            chapterHtmlCache[cacheKey]?.let { return it }
        }

        return chapterHtmlMutex.withLock(cacheKey) {
            synchronized(chapterHtmlCache) {
                chapterHtmlCache[cacheKey]?.let { return@withLock it }
            }

            val parts = chapter.url.split(CHAPTER_SEPARATOR, limit = 2)
            val chapterPath = if (parts.size == 2) parts[1] else chapter.url
            val htmlContent = executeInPluginContext(LNReaderOperation.CHAPTER, real) { bridge ->
                try {
                    bridge.parseChapter(chapterPath)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LNReaderResourceLimitException.find(e)?.let { throw it }
                    // Only a failed chapter needs its web page, so a successful load costs no extra plugin call.
                    val chapterWebUrl = runCatchingCancellable { bridge.resolveUrl(chapterPath, isNovel = false) }
                        .onFailure { LNReaderResourceLimitException.find(it)?.let { failure -> throw failure } }
                        .getOrNull()
                        ?: publicUrlFor(chapterPath.substringBefore("~~"))
                            .takeIf { it.startsWith("http", ignoreCase = true) }
                    throw rewriteChapterVerificationError(e, source, chapterWebUrl)
                }
            }
            if (htmlContent.isNotBlank()) {
                synchronized(chapterHtmlCache) {
                    chapterHtmlCache[cacheKey] = htmlContent
                }
            }
            htmlContent
        }
    }

    /**
     * Convert LNReader novel item to Kototoro Content model.
     */
    private fun LNReaderNovelItem.toContent(): Content {
        return Content(
            id = path.hashCode().toLong() and 0x7FFFFFFF,
            title = name,
            altTitles = emptySet(),
            url = path,
            publicUrl = publicUrl?.takeIf { it.isNotBlank() } ?: publicUrlFor(path),
            rating = 0f,
            contentRating = null,
            coverUrl = cover.ifBlank { null },
            tags = emptySet(),
            state = null,
            authors = emptySet(),
            description = null,
            source = source
        )
    }
}

internal fun isBrowserVerificationMessage(message: String?): Boolean {
    if (message.isNullOrBlank()) return false
    val lower = message.lowercase()
    return "open this chapter in webview" in lower ||
        "open in webview" in lower ||
        "verify in webview" in lower ||
        "browser verification" in lower ||
        "cloudflare turnstile" in lower
}

internal fun rewriteChapterVerificationError(
    error: Throwable,
    source: ContentSource,
    chapterBrowserUrl: String?,
): Throwable {
    val targetUrl = chapterBrowserUrl?.takeIf { it.startsWith("http", ignoreCase = true) }
        ?: return error
    val verification = lnReaderVerificationOf(error)
    if (verification is CloudFlareProtectedException) {
        val isSubApiChallenge = verification.method.equals("POST", ignoreCase = true) ||
            verification.originalUrl.contains("/api/", ignoreCase = true)
        if (isSubApiChallenge) {
            return InteractiveActionRequiredException(
                source = source,
                url = targetUrl,
                userAgent = verification.headers[CommonHeaders.USER_AGENT],
                bypassAdBlock = true,
            )
        }
        return verification
    }
    if (verification != null) return verification
    val hasVerificationMessage = generateSequence(error) { it.cause }
        .any { isBrowserVerificationMessage(it.message) }
    if (hasVerificationMessage) {
        return InteractiveActionRequiredException(
            source = source,
            url = targetUrl,
            bypassAdBlock = true,
        )
    }
    return error
}
