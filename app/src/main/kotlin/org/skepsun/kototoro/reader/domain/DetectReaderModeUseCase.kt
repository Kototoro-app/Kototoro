package org.skepsun.kototoro.reader.domain

import android.content.ContentResolver
import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.core.net.toFile
import androidx.core.net.toUri
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.skepsun.kototoro.core.network.ContentHttpClient
import org.skepsun.kototoro.core.network.imageproxy.ImageProxyInterceptor
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.ReaderMode
import org.skepsun.kototoro.core.util.ContentZipArchive
import org.skepsun.kototoro.core.util.ext.ensureSuccess
import org.skepsun.kototoro.core.util.ext.isContentZipUri
import org.skepsun.kototoro.core.util.ext.isFileUri
import org.skepsun.kototoro.core.util.ext.isZipUri
import org.skepsun.kototoro.core.util.ext.printStackTraceDebug
import org.skepsun.kototoro.local.domain.model.isLocalChapterUrl
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.util.runCatchingCancellable
import org.skepsun.kototoro.reader.core.ReaderModeDetection
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.ZipFile
import javax.inject.Inject

/** Tells webtoons from paged works by the size of one page. Reads only: storing the result is up to the caller. */
class DetectReaderModeUseCase @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: AppSettings,
    private val mangaRepositoryFactory: ContentRepository.Factory,
    @ContentHttpClient private val okHttpClient: OkHttpClient,
    private val imageProxyInterceptor: ImageProxyInterceptor,
) {

    /**
     * @param chapterId the chapter to look at, or null for the first one
     * @param loadedPages pages of that chapter when the reader already has them; otherwise the source is asked
     */
    suspend operator fun invoke(
        manga: Content,
        chapterId: Long?,
        loadedPages: List<ContentPage> = emptyList(),
    ): Verdict = withContext(Dispatchers.Default) {
        runCatchingCancellable {
            val pages = loadedPages.ifEmpty {
                val chapter = chapterId?.let(manga::findChapterById)
                    ?: manga.chapters?.firstOrNull()
                    ?: error("There are no chapters in this manga")
                mangaRepositoryFactory.create(manga.source).getPages(chapter)
            }
            val page = pages.getOrNull(ReaderModeDetection.probePageIndex(pages.size))
                ?: return@runCatchingCancellable Verdict.UNKNOWN
            val size = readPageSize(page)
            if (ReaderModeDetection.isWebtoonPage(size.width, size.height)) Verdict.WEBTOON else Verdict.PAGED
        }.getOrElse { e ->
            // A cancelled request may surface as an IOException; that is not a failed detection.
            currentCoroutineContext().ensureActive()
            e.printStackTraceDebug()
            Verdict.UNKNOWN
        }
    }

    private suspend fun readPageSize(page: ContentPage): PageSize {
        val url = if (page.url.isLocalChapterUrl()) {
            page.url
        } else {
            mangaRepositoryFactory.create(page.source).getPageUrl(page)
        }
        val uri = url.toUri()
        return when {
            url.startsWith("data:", ignoreCase = true) -> {
                val bytes = Base64.decode(url.substringAfter("base64,", ""), Base64.DEFAULT)
                getBitmapSize(ByteArrayInputStream(bytes))
            }

            uri.isZipUri() -> runInterruptible(Dispatchers.IO) {
                ZipFile(uri.schemeSpecificPart).use { zip ->
                    val entry = requireNotNull(zip.getEntry(uri.fragment)) { "Page is missing from the archive" }
                    zip.getInputStream(entry).use(::getBitmapSize)
                }
            }

            uri.isFileUri() -> runInterruptible(Dispatchers.IO) {
                uri.toFile().inputStream().use(::getBitmapSize)
            }

            uri.isContentZipUri() -> runInterruptible(Dispatchers.IO) {
                ContentZipArchive.withEntry(context.contentResolver, uri, ::getBitmapSize)
            }

            uri.scheme == ContentResolver.SCHEME_CONTENT -> runInterruptible(Dispatchers.IO) {
                val input = requireNotNull(context.contentResolver.openInputStream(uri)) { "Page is missing" }
                input.use(::getBitmapSize)
            }

            else -> {
                val request = PageLoader.createPageRequest(url, page)
                imageProxyInterceptor.interceptPageRequest(request, okHttpClient).ensureSuccess().use {
                    runInterruptible(Dispatchers.IO) {
                        getBitmapSize(it.body.byteStream())
                    }
                }
            }
        }
    }

    private fun getBitmapSize(input: InputStream): PageSize {
        val options = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeStream(input, null, options)?.recycle()
        check(options.outHeight > 0 && options.outWidth > 0) { "Cannot read the page size" }
        return PageSize(options.outWidth, options.outHeight)
    }

    private class PageSize(val width: Int, val height: Int)

    enum class Verdict {
        WEBTOON,
        PAGED,

        /** The page could not be read, so nothing is known about the work. */
        UNKNOWN,
    }
}
