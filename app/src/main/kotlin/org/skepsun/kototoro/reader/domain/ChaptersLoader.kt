package org.skepsun.kototoro.reader.domain

import android.util.Log
import androidx.annotation.CheckResult
import androidx.collection.LongSparseArray
import androidx.core.net.toUri
import dagger.hilt.android.scopes.ViewModelScoped
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.skepsun.kototoro.core.model.LocalMangaSource
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.model.isNsfw
import org.skepsun.kototoro.core.os.NetworkState
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.source.MihonModelRules
import org.skepsun.kototoro.core.util.ext.isFileUri
import org.skepsun.kototoro.core.util.ext.isContentZipUri
import org.skepsun.kototoro.core.util.ext.isZipUri
import org.skepsun.kototoro.core.util.ext.isPageEbookChapter
import org.skepsun.kototoro.details.data.ContentDetails
import org.skepsun.kototoro.local.data.isPdfPageUri
import org.skepsun.kototoro.local.epub.EpubStorageManager
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.reader.translate.domain.PageTextHistory
import org.skepsun.kototoro.reader.ui.pager.ReaderPage
import org.skepsun.kototoro.sourcescore.SourceProbeGate
import org.skepsun.kototoro.sourcescore.withUserProbeOrigin
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.model.getMergeKey
import org.skepsun.kototoro.core.model.mergeRepeated
import org.skepsun.kototoro.core.model.isManga
import org.skepsun.kototoro.core.model.getContentType
import javax.inject.Inject
import kotlin.math.abs

private const val PAGES_TRIM_THRESHOLD = 120
private const val READER_WINDOW_LOG_TAG = "ReaderWindow"

class LocalChapterPages @Inject constructor() {
    suspend fun load(chapter: ContentChapter): List<ContentPage> =
        org.skepsun.kototoro.local.data.input.LocalContentParser(chapter.url.toUri()).getPages(chapter)
}

@ViewModelScoped
class ChaptersLoader @Inject constructor(
    private val mangaRepositoryFactory: ContentRepository.Factory,
    private val settings: AppSettings,
    private val epubStorageManager: EpubStorageManager,
    private val networkState: NetworkState,
    private val pageTextHistory: PageTextHistory,
    private val localPages: LocalChapterPages = LocalChapterPages(),
) {

    @Volatile
    private var mangaId: Long = 0L

    @Volatile
    private var mangaUrl: String = ""

    private val chapters = LongSparseArray<ContentChapter>()
    private val chapterPages = ChapterPages()
    private val mutex = Mutex()

    val size: Int
        get() = chapters.size()

    /** Per-title override for sources that list chapters newest first. */
    @Volatile
    var isChaptersReversed: Boolean = false

    @Volatile
    private var readerIncognito: (() -> Boolean?)? = null

    /** The work's own rating; its source alone does not tell. */
    @Volatile
    private var isNsfwContent: Boolean = false

    /**
     * Makes this the loader of a reader. [incognito] is asked at every request, since the reader may still be deciding;
     * while it answers null nothing is recorded.
     */
    fun setReaderSession(incognito: () -> Boolean?) {
        readerIncognito = incognito
    }

    suspend fun init(manga: ContentDetails) = mutex.withLock {
        mangaId = manga.id
        val content = manga.toContent()
        mangaUrl = content.url
        isNsfwContent = content.isNsfw()
        chapters.clear()
        manga.allChapters.forEach {
            chapters.put(it.id, it)
        }
    }

    suspend fun loadPrevNextChapter(manga: ContentDetails, currentId: Long, isNext: Boolean): Boolean {
        val (chaptersList, index) = resolveChapterPosition(manga, currentId)
        if (index == -1) return false
        val newChapter = chaptersList.getOrNull(if (isNext) index + 1 else index - 1) ?: return false
        val newPages = loadChapter(newChapter.id)
        mutex.withLock {
            if (chapterPages.chaptersSize > 1) {
                // trim pages
                if (chapterPages.size > PAGES_TRIM_THRESHOLD) {
                    if (isNext) {
                        chapterPages.removeFirst()
                    } else {
                        chapterPages.removeLast()
                    }
                }
            }
            if (isNext) {
                chapterPages.addLast(newChapter.id, newPages)
            } else {
                chapterPages.addFirst(newChapter.id, newPages)
            }
        }
        return true
    }

    internal suspend fun loadReaderAdjacentChapter(
        manga: ContentDetails,
        currentId: Long,
        isNext: Boolean,
    ): AdjacentChapterLoad {
        val (chaptersList, currentIndex) = resolveChapterPosition(manga, currentId)
        if (currentIndex == -1) return AdjacentChapterLoad.ABSENT
        val targetIndex = if (isNext) currentIndex + 1 else currentIndex - 1
        val targetChapter = chaptersList.getOrNull(targetIndex) ?: return AdjacentChapterLoad.ABSENT
        adjacentChapterLoadBeforeFetching(
            hasPages = hasPages(targetChapter.id),
            offlineOrRestricted = networkState.isOfflineOrRestricted(),
            isLocal = { isChapterLocal(targetChapter.id) },
        )?.let { return it }

        // Not always equal to targetChapter: a source can list one chapter twice, with other details.
        val requestedChapter = chapters[targetChapter.id]
        val targetPages = loadChapter(targetChapter.id)
        mutex.withLock {
            // A details refresh or an explicit jump may have replaced the window during the fetch.
            if (currentId !in chapterPages || chapters[targetChapter.id] != requestedChapter) {
                return AdjacentChapterLoad.DEFERRED
            }
            if (targetChapter.id !in chapterPages) {
                if (isNext) {
                    chapterPages.addLast(targetChapter.id, targetPages)
                } else {
                    chapterPages.addFirst(targetChapter.id, targetPages)
                }
                Log.d(
                    READER_WINDOW_LOG_TAG,
                    "loader append current=$currentId next=$isNext target=${targetChapter.id} " +
                        "pages=${targetPages.size} loadedChapters=${chapterPages.chaptersSize}",
                )
            }
        }
        return AdjacentChapterLoad.AVAILABLE
    }

    /**
     * Adds the chapter next to [currentId] if it is downloaded; the source is not asked for anything. Until the source
     * has sent its details, the list can consist of downloads only. A chapter may then be missing in between, so this
     * leaves out neighbours whose numbers do not follow each other. Such a list is not sure to be in order either, so
     * there the numbers must also rise in the direction of reading.
     */
    internal suspend fun loadDownloadedNeighbour(manga: ContentDetails, currentId: Long, isNext: Boolean): Boolean {
        val (chaptersList, currentIndex) = resolveChapterPosition(manga, currentId)
        val current = chaptersList.getOrNull(currentIndex) ?: return false
        val neighbour = chaptersList.getOrNull(if (isNext) currentIndex + 1 else currentIndex - 1) ?: return false
        val isInOrder = !manga.listedContent.chapters.isNullOrEmpty() ||
            if (isNext) neighbour.number > current.number else neighbour.number < current.number
        return isInOrder && current.isNumberedNextTo(neighbour) && isChapterLocal(neighbour.id) &&
            loadReaderAdjacentChapter(manga, currentId, isNext) == AdjacentChapterLoad.AVAILABLE
    }

    /**
     * Drops the chapters loaded around [currentId] when they are not its neighbours in the list of [manga]. Returns true
     * if it did.
     */
    internal suspend fun dropDetachedChapters(manga: ContentDetails, currentId: Long): Boolean = mutex.withLock {
        val loadedIds = snapshot().map { it.chapterId }.distinct()
        val loadedIndex = loadedIds.indexOf(currentId)
        val (chaptersList, listIndex) = resolveChapterPosition(manga, currentId)
        if (loadedIndex == -1 || listIndex == -1) return false
        val areNeighbours = loadedIds.withIndex().all { (i, id) ->
            i == loadedIndex || chaptersList.getOrNull(listIndex + i - loadedIndex)?.id == id
        }
        if (!areNeighbours) retainChapter(currentId)
        !areNeighbours
    }

    suspend fun keepOnlyChapter(chapterId: Long) = mutex.withLock { retainChapter(chapterId) }

    private fun retainChapter(chapterId: Long) {
        if (chapterId !in chapterPages) {
            chapterPages.clear()
            return
        }
        while (chapterPages.chaptersSize > 1) {
            if (chapterPages.first().chapterId != chapterId) {
                chapterPages.removeFirst()
            } else if (chapterPages.last().chapterId != chapterId) {
                chapterPages.removeLast()
            } else {
                break
            }
        }
    }

    @CheckResult
    suspend fun loadSingleChapter(chapterId: Long): Boolean {
        val pages = loadChapter(chapterId)
        return mutex.withLock {
            chapterPages.clear()
            chapterPages.addLast(chapterId, pages)
            pages.isNotEmpty()
        }
    }

    suspend fun loadLocalChapters() {
        val localChapters = mutex.withLock {
            buildList(chapters.size()) {
                for (i in 0 until chapters.size()) {
                    chapters.valueAt(i).takeIf { it.isLocalPageSource() }?.let(::add)
                }
            }
        }
        localChapters.forEach { chapter ->
            if (hasPages(chapter.id)) {
                return@forEach
            }
            val pages = loadChapter(chapter.id)
            mutex.withLock {
                if (chapter.id !in chapterPages) {
                    chapterPages.addLast(chapter.id, pages)
                }
            }
        }
    }

    fun peekChapter(chapterId: Long): ContentChapter? = chapters[chapterId]

    fun isChapterLocal(chapterId: Long): Boolean {
        val chapter = chapters[chapterId] ?: return false
        return chapter.isLocalPageSource() || findPageEbookFile(chapter) != null
    }

    private fun findPageEbookFile(chapter: ContentChapter) = epubStorageManager.findPageEbookFile(
        mangaId = mangaId,
        chapterId = chapter.id,
        fallbackChapterIds = MihonModelRules.legacyChapterIds(chapter.url, chapter.source.name, mangaUrl),
    )

    fun hasPages(chapterId: Long): Boolean {
        return chapterId in chapterPages
    }

    fun getPages(chapterId: Long): List<ContentPage> = synchronized(chapterPages) {
        return chapterPages.subList(chapterId).map { it.toContentPage() }
    }

    fun getPagesCount(chapterId: Long): Int {
        return synchronized(chapterPages) { chapterPages.size(chapterId) }
    }

    fun last() = chapterPages.last()

    fun first() = chapterPages.first()

    fun snapshot() = synchronized(chapterPages) { chapterPages.toList() }

    fun snapshotReaderWindow(currentChapterId: Long, adjacentPageCount: Int): List<ReaderPage> {
        return chapterPages.readerWindow(currentChapterId, adjacentPageCount)
    }

    private fun resolveChapterPosition(
        manga: ContentDetails,
        currentId: Long,
    ): Pair<List<ContentChapter>, Int> {
        val contentType = manga.toContent().source.getContentType()
        val currentChapter = peekChapter(currentId) ?: manga.allChapters.find { it.id == currentId }
        val mergeBranches = settings.isMergeRepeatedChapters && contentType.isManga()
        val chaptersList = resolveReaderChapterCatalog(manga, currentChapter, mergeBranches, isChaptersReversed)
        var index = chaptersList.indexOfFirst { it.id == currentId }
        if (index == -1 && currentChapter != null && mergeBranches) {
            val currentKey = currentChapter.getMergeKey()
            index = chaptersList.indexOfFirst { it.getMergeKey() == currentKey }
        }
        return chaptersList to index
    }

    private suspend fun loadChapter(chapterId: Long): List<ReaderPage> {
        val chapter = checkNotNull(chapters[chapterId]) { "Requested chapter not found" }
        val basePages = when {
            chapter.isLocalPageSource() -> localPages.load(chapter)

            else -> {
                val localPageEbook = findPageEbookFile(chapter)
                if (localPageEbook != null) {
                    val localUri = android.net.Uri.fromFile(localPageEbook)
                    val localChapter = chapter.copy(url = localUri.toString(), source = LocalMangaSource)
                    org.skepsun.kototoro.local.data.input.LocalContentParser(localUri).getPages(localChapter)
                } else {
                    val repo = mangaRepositoryFactory.create(chapter.source)
                    val session = readerIncognito
                    val allowProbe = SourceProbeGate.canMarkUserRequest(
                        settings = settings,
                        isNsfw = isNsfwContent || chapter.source.isNsfw(),
                        sessionIncognito = session?.invoke(),
                        readerSession = session != null,
                    )
                    val remotePages = withUserProbeOrigin(allowProbe) { repo.getPages(chapter) }
                    if (remotePages.size == 1 && chapter.isPageEbookChapter(remotePages)) {
                        val pageUri = remotePages[0].url.toUri()
                        if (
                            pageUri.isFileUri() ||
                            pageUri.isZipUri() ||
                            pageUri.isContentZipUri() ||
                            pageUri.isPdfPageUri() ||
                            pageUri.scheme == "content"
                        ) {
                            org.skepsun.kototoro.local.data.input.LocalContentParser(pageUri).getPages(
                                chapter.copy(url = remotePages[0].url),
                            )
                        } else {
                            remotePages
                        }
                    } else {
                        remotePages
                    }
                }
            }
        }
        pageTextHistory.setChapterPages(basePages.map { it.id })
        return basePages.mapIndexed { index, page ->
            ReaderPage(page, index, chapterId)
        }
    }

    private fun ContentChapter.isLocalPageSource(): Boolean {
        val uri = url.toUri()
        return uri.isFileUri() ||
            uri.isZipUri() ||
            uri.isContentZipUri() ||
            uri.isPdfPageUri() ||
            uri.scheme == "content" ||
            uri.scheme == "epub" ||
            uri.scheme == "localepub" ||
            source.isLocal
    }
}

internal enum class AdjacentChapterLoad { AVAILABLE, ABSENT, DEFERRED }

// Automatic loading must not contact a source while offline just because
// a downloaded chapter still has a remote neighbor in the cached catalog.
internal inline fun adjacentChapterLoadBeforeFetching(
    hasPages: Boolean,
    offlineOrRestricted: Boolean,
    isLocal: () -> Boolean,
): AdjacentChapterLoad? = when {
    hasPages -> AdjacentChapterLoad.AVAILABLE
    offlineOrRestricted && !isLocal() -> AdjacentChapterLoad.DEFERRED
    else -> null
}

/** A source can list one chapter twice. Reading passes it once, or the reader would go back to the first place. */
internal fun List<ContentChapter>.withoutRepeatedIds(): List<ContentChapter> = distinctBy(ContentChapter::id)

internal fun ContentChapter.isNumberedNextTo(other: ContentChapter): Boolean =
    number > 0f && other.number > 0f && volume == other.volume && abs(number - other.number) <= 1f

internal fun resolveReaderChapterCatalog(
    manga: ContentDetails,
    currentChapter: ContentChapter?,
    mergeBranches: Boolean,
    reversed: Boolean = false,
): List<ContentChapter> {
    val catalog = if (mergeBranches) {
        manga.chapters.values.flatten().withoutRepeatedIds().mergeRepeated()
    } else if (currentChapter != null) {
        manga.chapters[currentChapter.branch].orEmpty().withoutRepeatedIds()
    } else {
        manga.allChapters.withoutRepeatedIds()
    }
    return if (reversed) catalog.asReversed() else catalog
}
