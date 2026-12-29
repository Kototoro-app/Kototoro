package org.skepsun.kototoro.core.parser

import android.util.Log
import coil3.request.CachePolicy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.BuildConfig
import org.skepsun.kototoro.core.cache.MemoryContentCache
import org.skepsun.kototoro.core.cache.SafeDeferred
import org.skepsun.kototoro.core.util.MultiMutex
import org.skepsun.kototoro.core.util.ext.processLifecycleScope
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.sourcescore.ContentProbeOperation
import org.skepsun.kototoro.sourcescore.ContentProbeSuppressed
import org.skepsun.kototoro.sourcescore.ProbeEligibilityGuard
import org.skepsun.kototoro.sourcescore.SourceProbeSubject
import org.skepsun.kototoro.sourcescore.SourceProbeTracker
import org.skepsun.kototoro.sourcescore.domain.ProbeOrigin
import org.skepsun.kototoro.sourcescore.domain.SourceOp
import org.skepsun.kototoro.sourcescore.domain.SourceProbeOutcome
import kotlin.coroutines.EmptyCoroutineContext

abstract class CachingContentRepository(
    private val cache: MemoryContentCache,
    private val probes: SourceProbeTracker? = null,
    private val workScope: CoroutineScope? = null,
) : ContentRepository, SourceProbeSubject {

    private val detailsMutex = MultiMutex<ContentCacheLockKey>()
    private val relatedContentMutex = MultiMutex<ContentCacheLockKey>()
    private val pagesMutex = MultiMutex<ContentCacheLockKey>()

    final override suspend fun getDetails(manga: Content): Content = getDetails(manga, CachePolicy.ENABLED)

    final override suspend fun getDetails(
        manga: Content,
        fetchMode: ContentRepository.DetailsFetchMode,
    ): Content = when (fetchMode) {
        ContentRepository.DetailsFetchMode.ALLOW_CACHE -> getDetails(manga, CachePolicy.ENABLED)
        ContentRepository.DetailsFetchMode.FORCE_REFRESH -> getDetails(manga, CachePolicy.WRITE_ONLY)
        ContentRepository.DetailsFetchMode.CHAPTERS_REFRESH -> {
            val origin = currentCoroutineContext()[ProbeOrigin]
            detailsMutex.withLock(manga.cacheLockKey()) {
                asyncSafe {
                    measure(SourceOp.CHAPTERS, origin, ::chaptersOutcome) { getChaptersImpl(manga) }
                }
            }.await()
        }
    }

    final override suspend fun getPages(chapter: ContentChapter, nextChapterUrl: String?): List<ContentPage> {
        val context = currentCoroutineContext()
        val origin = context[ProbeOrigin]
        val suppressed = context[ContentProbeSuppressed] != null
        return pagesMutex.withLock(chapter.cacheLockKey()) {
            val cacheUrl = chapter.cacheUrl()
            cache.getPages(source, cacheUrl)?.let {
                if (it.isNotEmpty()) {
                    Log.d("CachingRepo", "getPages cache-hit chapterId=${chapter.id} url=${chapter.url} pages=${it.size}")
                    return it
                }
                Log.d("CachingRepo", "getPages empty cache ignored chapterId=${chapter.id} url=${chapter.url}")
            }
            val pages = asyncSafe {
                Log.d("CachingRepo", "getPages getPagesImpl chapterId=${chapter.id} url=${chapter.url}")
                measure(SourceOp.CONTENT, origin.takeUnless { suppressed }, ::pagesOutcome) {
                    getPagesImpl(chapter, nextChapterUrl).distinctById()
                }
            }
            cache.putPages(source, cacheUrl, pages)
            pages
        }.await()
    }

    final override suspend fun getRelated(seed: Content): List<Content> = relatedContentMutex.withLock(seed.cacheLockKey()) {
        cache.getRelatedContent(source, seed.url)?.let { return it }
        val related = asyncSafe {
            getRelatedContentImpl(seed).filterNot { it.id == seed.id }
        }
        cache.putRelatedContent(source, seed.url, related)
        related
    }.await()

    suspend fun getDetails(manga: Content, cachePolicy: CachePolicy): Content = detailsMutex.withLock(manga.cacheLockKey()) {
        val origin = currentCoroutineContext()[ProbeOrigin]
        if (cachePolicy.readEnabled) {
            cache.getDetails(source, manga.url)?.let { return it }
        }
        val details = asyncSafe {
            var chapters: SourceProbeOutcome? = null
            measure(SourceOp.DETAILS, origin, {
                chapters = chaptersOutcome(it)
                SourceProbeOutcome.OK
            }) {
                getDetailsImpl(manga)
            }.also {
                // Chapters arrive with the details: same outcome, no time of their own.
                probes?.recordDerived(this@CachingContentRepository, SourceOp.CHAPTERS, origin, chapters)
            }
        }
        if (cachePolicy.writeEnabled) {
            cache.putDetails(source, manga.url, details)
        }
        details
    }.await()

    suspend fun peekDetails(manga: Content): Content? {
        return cache.getDetails(source, manga.url)
    }

    fun invalidateCache() {
        cache.clear(source)
    }

    protected abstract suspend fun getDetailsImpl(manga: Content): Content

    /**
     * [manga] with a fresh chapter list ([ContentRepository.DetailsFetchMode.CHAPTERS_REFRESH]). Sources that can
     * fetch chapters without the details page override this; the rest refresh everything.
     */
    protected open suspend fun getChaptersImpl(manga: Content): Content = getDetailsImpl(manga)

    protected abstract suspend fun getRelatedContentImpl(seed: Content): List<Content>

    protected abstract suspend fun getPagesImpl(chapter: ContentChapter, nextChapterUrl: String? = null): List<ContentPage>

    override suspend fun getChapterContent(chapter: ContentChapter, nextChapterUrl: String?): org.skepsun.kototoro.parsers.model.NovelChapterContent? = null

    /**
     * Runs one novel/video chapter-content fetch under the `content` probe, suppressing inner page probes so a repo that
     * implements text through pages is counted only once. [success] returns null when this way
     * of asking does not apply, which records nothing and leaves an earlier answer for the same chapter alone.
     */
    protected suspend fun <T> measureContent(
        success: (T) -> SourceProbeOutcome?,
        block: suspend () -> T,
    ): T {
        val origin = currentCoroutineContext()[ProbeOrigin]
        return withContext(ContentProbeSuppressed) { measure(SourceOp.CONTENT, origin, success, block) }
    }

    /** [measureContent] for a source that hands its links out one by one; see [SourceProbeTracker.measureFlow]. */
    protected fun <T> measureContentFlow(upstream: Flow<T>, isAnswer: (T) -> Boolean): Flow<T> =
        probes?.measureFlow(this, SourceOp.CONTENT, upstream, isAnswer) ?: upstream

    private suspend fun <T> measure(
        op: SourceOp,
        origin: ProbeOrigin?,
        success: (T) -> SourceProbeOutcome?,
        block: suspend () -> T,
    ): T = if (probes == null) block() else probes.measure(this, op, origin, success, block)

    /** Closed until a repository knows that its source is at its public address. */
    override fun isProbeEligible(): Boolean = false

    protected open fun pagesOutcome(pages: List<ContentPage>): SourceProbeOutcome =
        if (pages.isEmpty()) SourceProbeOutcome.EMPTY else SourceProbeOutcome.OK

    private fun chaptersOutcome(content: Content): SourceProbeOutcome? = content.chapters?.let {
        if (it.isEmpty()) SourceProbeOutcome.EMPTY else SourceProbeOutcome.OK
    }

    private suspend fun <T> asyncSafe(block: suspend CoroutineScope.() -> T): SafeDeferred<T> {
        var dispatcher = currentCoroutineContext()[CoroutineDispatcher.Key]
        if (dispatcher == null || dispatcher is MainCoroutineDispatcher) {
            dispatcher = Dispatchers.Default
        }
        // The work outlives its caller and keeps nothing of its context but the chapter the request belongs to and
        // whether that may still be recorded.
        val operation = currentCoroutineContext()[ContentProbeOperation] ?: EmptyCoroutineContext
        val guard = currentCoroutineContext()[ProbeEligibilityGuard] ?: ProbeEligibilityGuard(this)
        return SafeDeferred(
            (workScope ?: processLifecycleScope).async(dispatcher + operation + guard) {
                runCatchingCancellable { block() }
            },
        )
    }

    private fun List<ContentPage>.distinctById(): List<ContentPage> {
        if (isEmpty()) {
            return emptyList()
        }
        val result = ArrayList<ContentPage>(size)
        val set = HashSet<String>(size)
        for (page in this) {
            val key = "${page.id}#${page.url}"
            if (set.add(key)) {
                result.add(page)
            } else if (BuildConfig.DEBUG) {
                Log.w(null, "Duplicate page: $page")
            }
        }
        return result
    }

    private fun Content.cacheLockKey() = ContentCacheLockKey(
        source = source.name,
        url = url.ifBlank { publicUrl }.ifBlank { id.toString() },
    )

    private fun ContentChapter.cacheLockKey() = ContentCacheLockKey(
        source = source.name,
        url = cacheUrl(),
    )

    private fun ContentChapter.cacheUrl() = "$id#${url.ifBlank { id.toString() }}"

    private data class ContentCacheLockKey(
        val source: String,
        val url: String,
    )
}
