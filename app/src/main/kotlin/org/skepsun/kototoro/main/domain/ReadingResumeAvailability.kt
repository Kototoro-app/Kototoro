package org.skepsun.kototoro.main.domain

import android.content.Context
import android.net.Uri
import com.hippo.unifile.UniFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.model.ContentHistory
import org.skepsun.kototoro.core.model.isLocal
import org.skepsun.kototoro.core.model.looksLikeLocalVideoContent
import org.skepsun.kototoro.core.os.NetworkState
import org.skepsun.kototoro.history.data.HistoryRepository
import org.skepsun.kototoro.local.data.LocalMangaRepository
import org.skepsun.kototoro.local.data.index.LocalContentIndex
import org.skepsun.kototoro.local.domain.model.isLocalChapterUrl
import org.skepsun.kototoro.local.epub.resolveLocalEpubFile
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.reader.ui.FULLY_READ_CHAPTER_ID
import org.skepsun.kototoro.reader.ui.ReaderState
import org.skepsun.kototoro.video.data.VideoDownloadIndex
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class ResumeDestination(
    val state: ReaderState?,
    val localVideoUrl: String? = null,
)

@Singleton
class ReadingResumeAvailability @Inject constructor(
    @ApplicationContext private val context: Context,
    private val networkState: NetworkState,
    private val historyRepository: HistoryRepository,
    private val localIndex: LocalContentIndex,
    private val videoIndex: VideoDownloadIndex,
    private val localRepository: LocalMangaRepository,
) {
    // A file removed outside the app emits no storage event; a failed tap asks observers to look again.
    private val rechecks = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    fun observe(content: Content): Flow<Boolean> = networkState.flatMapLatest { online ->
        if (online) {
            flowOf(true)
        } else {
            val chapterId = historyRepository.observeOne(content.id)
                .map { it?.chapterId }
                .distinctUntilChanged()
            val storageChanges = merge(
                localIndex.observeChanges(),
                videoIndex.changes.filter { it == content.id }.map { Unit },
                rechecks,
            ).onStart { emit(Unit) }
            combine(chapterId, storageChanges) { id, _ -> id }
                .mapLatest { findOfflineDestination(content, it) != null }
        }
    }.distinctUntilChanged()

    suspend fun resolve(content: Content, history: ContentHistory?): ResumeDestination? {
        val state = history?.let(::ReaderState)
        if (networkState.value) return ResumeDestination(state)
        val destination = findOfflineDestination(content, state?.chapterId)
        if (destination == null) {
            rechecks.tryEmit(Unit)
            return null
        }
        return destination.copy(state = state)
    }

    private suspend fun findOfflineDestination(content: Content, chapterId: Long?): ResumeDestination? {
        return resolveOfflineResume(
            chapterId = chapterId,
            isVideo = content.looksLikeLocalVideoContent(),
            findDownloadedVideo = { id ->
                withContext(Dispatchers.IO) {
                    videoIndex.getUri(content.id, id)?.toString()?.takeIf(::hasReadablePayload)
                }
            },
            findLocalChapter = { id ->
                withContext(Dispatchers.IO) {
                    runCatchingCancellable {
                        // Imported titles resolve their own root; remote titles use only their indexed
                        // download root. Never scan the library just to decide if a FAB is visible.
                        val details = localIndex.getIndexed(content.id, withDetails = true)?.manga
                            ?: if (content.isLocal) localRepository.getDetails(content) else null
                        details?.chapters?.firstOrNull { it.id == id }?.url
                            ?.takeIf(String::isLocalChapterUrl)
                            ?.takeIf(::hasReadablePayload)
                    }.getOrNull()
                }
            },
        )
    }

    private fun hasReadablePayload(url: String): Boolean {
        val uri = Uri.parse(url)
        return when (uri.scheme?.lowercase()) {
            "file", "zip", "cbz", "file+zip", "file+pdf" ->
                uri.path?.let(::File)?.let { it.canRead() && (it.isDirectory || it.length() > 0L) } == true
            "content", "content+zip", "content+pdf" -> runCatching {
                val underlyingUri = uri.buildUpon().scheme("content").fragment(null).build()
                UniFile.fromUri(context, underlyingUri)?.let { it.exists() && it.canRead() } == true
            }.getOrDefault(false)
            "localepub" -> resolveLocalEpubFile(url.substringBeforeLast("#chapter/"))?.let {
                it.isFile && it.canRead() && it.length() > 0L
            } == true
            else -> false
        }
    }
}

internal suspend fun resolveOfflineResume(
    chapterId: Long?,
    isVideo: Boolean,
    findDownloadedVideo: suspend (Long) -> String?,
    findLocalChapter: suspend (Long) -> String?,
): ResumeDestination? {
    val id = chapterId?.takeUnless { it == 0L || it == FULLY_READ_CHAPTER_ID } ?: return null
    if (isVideo) {
        val url = findDownloadedVideo(id) ?: findLocalChapter(id) ?: return null
        return ResumeDestination(state = null, localVideoUrl = url)
    }
    return if (findLocalChapter(id) != null) ResumeDestination(state = null) else null
}
