package org.skepsun.kototoro.details.domain

import android.content.Context
import androidx.collection.LruCache
import com.hippo.unifile.UniFile
import dagger.hilt.android.qualifiers.ApplicationContext
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.model.getContentType
import org.skepsun.kototoro.core.model.isManga
import org.skepsun.kototoro.core.util.ext.isFileUri
import org.skepsun.kototoro.core.util.ext.isZipUri
import org.skepsun.kototoro.local.data.LocalMangaRepository
import org.skepsun.kototoro.local.data.input.LocalContentParser
import org.skepsun.kototoro.reader.novel.NovelContentLoader
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import java.io.File
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Page count and on-disk size of a downloaded chapter; [bytes] is null when the storage cannot report it and [pages]
 * is null for a video episode, which is a single file. A novel chapter reports only [words].
 */
data class LocalChapterStats(
    val pages: Int?,
    val bytes: Long?,
    val words: Int? = null,
    val durationMillis: Long? = null,
)

/**
 * Reads the page count and size of a downloaded image chapter, the size of a downloaded video, or the length of a downloaded novel chapter, for the chapter list (#703).
 *
 * Only local storage is consulted, so nothing here reaches a source. Answers are remembered for the session; a failed
 * read is not, so the chapter is measured again the next time it scrolls into view.
 */
@Singleton
class LocalChapterStatsResolver @Inject constructor(
    @ApplicationContext private val context: Context,
    private val novelContentLoader: NovelContentLoader,
    private val localRepository: LocalMangaRepository,
) {

    private val cache = LruCache<String, LocalChapterStats>(MAX_CACHED_CHAPTERS)
    private val permits = Semaphore(MAX_CONCURRENT_LOOKUPS)
    private val durationReader = LocalVideoDurationReader(context)
    private val durationCache = LruCache<String, Long>(MAX_CACHED_CHAPTERS)
    // Provider/native metadata may take longer than a size lookup. Do not compete for the existing size permits.
    private val durationPermit = Semaphore(1)

    private fun ContentChapter.isVideo(): Boolean = source.getContentType().let {
        it == ContentType.VIDEO || it == ContentType.HENTAI_VIDEO
    }

    private fun ContentChapter.isNovel(): Boolean = source.getContentType().let {
        it == ContentType.NOVEL || it == ContentType.HENTAI_NOVEL
    }

    fun supports(chapter: ContentChapter): Boolean =
        chapter.isVideo() || chapter.isNovel() || chapter.source.getContentType().isManga()

    suspend fun stats(chapter: ContentChapter, videoStatsUri: String? = null): LocalChapterStats? {
        if (!supports(chapter)) return null
        val isVideo = chapter.isVideo()
        val statsUrl = if (isVideo) videoStatsUri ?: chapter.url else chapter.url
        val key = "${chapter.id}:$statsUrl"
        cache[key]?.let { return it }
        return permits.withPermit {
            runCatchingCancellable {
                withContext(Dispatchers.IO) {
                    if (chapter.isNovel()) return@withContext LocalChapterStats(null, null, novelWords(chapter))
                    if (isVideo) {
                        val bytes = videoSize(statsUrl.toUri())?.takeIf { it > 0 } ?: return@withContext null
                        return@withContext LocalChapterStats(null, bytes)
                    }
                    val pages = LocalContentParser(chapter.url.toUri()).getPages(chapter)
                    LocalChapterStats(pages.size, measure(pages))
                }
            }.getOrNull()
        }?.also { cache.put(key, it) }
    }

    /** Called independently after the existing row stats, so a slow/failed duration never delays size. */
    suspend fun videoDurationMillis(chapter: ContentChapter, videoStatsUri: String?): Long? {
        if (!chapter.isVideo()) return null
        val uri = (videoStatsUri ?: chapter.url).toUri()
        if (!isLocalVideoMetadataScheme(uri.scheme)) return null
        val key = "${chapter.id}:$uri"
        durationCache[key]?.let { return it }
        return durationPermit.withPermit {
            durationCache[key] ?: durationReader.read(uri)?.also { durationCache.put(key, it) }
        }
    }

    /**
     * Reads the downloaded text through the reader's own loader, with the local repository so a chapter it cannot find
     * on disk ends as "unknown" instead of reaching a source. Text rules are off: the count is of the saved text.
     */
    private suspend fun novelWords(chapter: ContentChapter): Int? {
        val text = novelContentLoader.loadChapterContent(
            repository = localRepository,
            chapter = chapter,
            replaceRulesEnabled = false,
        )
        return countWords(text).takeIf { it > 0 }
    }

    private fun videoSize(uri: android.net.Uri): Long? = when {
        uri.isFileUri() -> File(uri.path ?: return null).takeIf { it.isFile }?.length()
        uri.scheme == "content" -> UniFile.fromUri(context, uri)?.takeIf { it.isFile }?.length()
        else -> null
    }

    /** Sums the files behind [pages]; one unreadable page (SAF, PDF) makes the whole size unknown rather than wrong. */
    private fun measure(pages: List<ContentPage>): Long? {
        var total = 0L
        val archives = HashMap<String, ZipFile>()
        try {
            for (page in pages) {
                val uri = page.url.toUri()
                total += when {
                    uri.isZipUri() -> {
                        val path = uri.path ?: return null
                        val zip = archives.getOrPut(path) { ZipFile(File(path)) }
                        zip.getEntry(uri.fragment.orEmpty().removePrefix("/"))?.size?.takeIf { it >= 0 } ?: return null
                    }

                    uri.isFileUri() -> File(uri.path ?: return null).takeIf { it.isFile }?.length() ?: return null
                    else -> return null
                }
            }
        } finally {
            archives.values.forEach { runCatching { it.close() } }
        }
        return total
    }

    private companion object {

        /** One per CJK character, one per run of other letters or digits, so it reads as characters or words. */
        fun countWords(text: CharSequence): Int {
            var count = 0
            var inWord = false
            var i = 0
            while (i < text.length) {
                val cp = Character.codePointAt(text, i)
                i += Character.charCount(cp)
                when {
                    isCjk(cp) -> {
                        count++
                        inWord = false
                    }

                    Character.isLetterOrDigit(cp) -> {
                        if (!inWord) count++
                        inWord = true
                    }

                    else -> inWord = false
                }
            }
            return count
        }

        private fun isCjk(cp: Int): Boolean = Character.UnicodeScript.of(cp).let {
            it == Character.UnicodeScript.HAN || it == Character.UnicodeScript.HIRAGANA ||
                it == Character.UnicodeScript.KATAKANA || it == Character.UnicodeScript.HANGUL
        }

        const val MAX_CACHED_CHAPTERS = 1024
        const val MAX_CONCURRENT_LOOKUPS = 2
    }
}
