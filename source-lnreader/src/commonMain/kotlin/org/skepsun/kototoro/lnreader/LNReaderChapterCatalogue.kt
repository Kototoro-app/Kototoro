package org.skepsun.kototoro.lnreader

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.skepsun.kototoro.core.source.SourceChallengeException
import org.skepsun.kototoro.core.source.SourceRateLimitException

/** No incomplete chapter snapshot should be persisted as a successfully refreshed catalogue. */
class LNReaderChapterCatalogueException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    companion object {
        fun find(error: Throwable): LNReaderChapterCatalogueException? =
            generateSequence(error) { it.cause }.take(16).filterIsInstance<LNReaderChapterCatalogueException>().firstOrNull()
    }
}

private const val MAX_CHAPTER_PAGES = 500
internal const val MAX_CHAPTER_ITEMS = 100_000
private const val MAX_CATALOGUE_MILLIS = 180_000L

/**
 * LNReader's first page is normally in parseNovel; older plugins instead return an empty list and a page count.
 * A positive totalPages is the number of 1-based pages. Without it, ChapterItem.page is a grouping label for
 * chapters already present (e.g. RoyalRoad volumes), not a cursor to follow.
 *
 * Keep the first loaded page exactly as it was returned and retain raw encounter indices even when overlaps on
 * subsequent pages are removed: the existing chapter IDs include these indices. Do not reorder by guessed numbers.
 * A valid empty page may represent a source-side filter; an entirely repeated nonempty page is no progress.
 */
suspend fun collectLNReaderChapterPages(
    details: LNReaderNovelDetails,
    log: (String) -> Unit = {},
    rethrowPlatformFatal: (Exception) -> Unit = {},
    pause: suspend (Long) -> Unit = { delay(it) },
    fetchPage: suspend (String) -> List<LNReaderChapter>,
): List<IndexedValue<LNReaderChapter>> {
    val total = details.totalPages
    if (total !in 0..MAX_CHAPTER_PAGES) {
        throw LNReaderChapterCatalogueException("LNReader chapter page count $total exceeds supported range (0..$MAX_CHAPTER_PAGES)")
    }
    if (details.chapters.size > MAX_CHAPTER_ITEMS) {
        throw LNReaderChapterCatalogueException("LNReader chapter catalogue exceeds the $MAX_CHAPTER_ITEMS item limit")
    }
    if (total == 0 || total == 1 && details.chapters.isNotEmpty()) return details.chapters.withIndex().toList()

    return withTimeoutOrNull(MAX_CATALOGUE_MILLIS) {
        val result = mutableListOf<IndexedValue<LNReaderChapter>>()
        val previousPaths = HashSet<String>()
        var rawIndex = 0
        fun append(pageChapters: List<LNReaderChapter>, page: Int) {
            if (pageChapters.size > MAX_CHAPTER_ITEMS - rawIndex) {
                throw LNReaderChapterCatalogueException("LNReader chapter catalogue exceeds the $MAX_CHAPTER_ITEMS item limit")
            }
            var added = 0
            pageChapters.forEach { chapter ->
                if (chapter.path !in previousPaths) {
                    result += IndexedValue(rawIndex, chapter)
                    added++
                }
                rawIndex++
            }
            pageChapters.forEach { previousPaths += it.path }
            if (pageChapters.isNotEmpty() && added == 0) {
                throw LNReaderChapterCatalogueException("LNReader chapter page $page/$total repeated earlier chapters")
            }
        }
        append(details.chapters, 1)
        val first = if (details.chapters.isEmpty()) 1 else 2
        for (page in first..total) {
            if (page > first || details.chapters.isNotEmpty()) pause(300L)
            var retries = 0
            while (true) {
                try {
                    append(fetchPage(page.toString()), page)
                    break
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    rethrowPlatformFatal(error)
                    if (error is SourceChallengeException) throw error
                    SourceRateLimitException.find(error)?.let { throw it }
                    LNReaderChapterCatalogueException.find(error)?.let { throw it }
                    retries++
                    if (retries >= 3) {
                        throw LNReaderChapterCatalogueException(
                            "Could not load LNReader chapter page $page/$total: " + error.message.orEmpty(), error,
                        )
                    }
                    log("parsePage($page/$total) attempt $retries failed: " + error.message.orEmpty())
                    pause(1000L * retries)
                }
            }
        }
        result
    } ?: throw LNReaderChapterCatalogueException("LNReader chapter catalogue timed out after ${MAX_CATALOGUE_MILLIS / 1000} seconds; retry later")
}
