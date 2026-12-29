package org.skepsun.kototoro.reader.domain

import android.content.ContentResolver
import android.graphics.BitmapFactory
import android.net.Uri
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.skepsun.kototoro.core.network.imageproxy.ImageProxyInterceptor
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.core.util.ContentZipArchive
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentPage
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.reader.domain.DetectReaderModeUseCase.Verdict
import java.io.IOException
import kotlin.time.Duration.Companion.seconds

class DetectReaderModeUseCaseTest {

    private val source = mockk<ContentSource> { every { name } returns "TEST" }
    private val chapter = ContentChapter(
        id = 5L,
        title = null,
        number = 1f,
        volume = 0,
        url = "/work/5",
        scanlator = null,
        uploadDate = 0L,
        branch = null,
        source = source,
    )
    private val manga = Content(
        id = 7L,
        title = "Work",
        altTitles = emptySet(),
        url = "/work",
        publicUrl = "https://example.org/work",
        rating = -1f,
        contentRating = null,
        coverUrl = null,
        tags = emptySet(),
        state = null,
        authors = emptySet(),
        source = source,
        chapters = listOf(chapter),
    )
    private val pages = List(3) { ContentPage(id = it.toLong(), url = "https://example.org/$it", preview = null, source = source) }
    private val repository = mockk<ContentRepository> {
        coEvery { getPages(chapter) } returns pages
        coEvery { getPageUrl(any()) } answers { firstArg<ContentPage>().url }
    }
    private val interceptor = mockk<ImageProxyInterceptor>()
    private val contentResolver = mockk<ContentResolver>()
    private val detect = DetectReaderModeUseCase(
        context = mockk { every { contentResolver } returns this@DetectReaderModeUseCaseTest.contentResolver },
        settings = mockk(),
        mangaRepositoryFactory = mockk { every { create(source) } returns repository },
        okHttpClient = mockk(),
        imageProxyInterceptor = interceptor,
    )

    @BeforeEach
    fun setUp() {
        mockkStatic(Uri::class, BitmapFactory::class)
        every { Uri.parse(any()) } returns mockk { every { scheme } returns "https" }
        coEvery { interceptor.interceptPageRequest(any(), any()) } answers { response(firstArg(), 200) }
    }

    @AfterEach
    fun tearDown() = unmockkStatic(Uri::class, BitmapFactory::class)

    @Test
    fun `a tall page is a webtoon and a normal one is not`() = runTest(timeout = 30.seconds) {
        pageSize(800, 1441)
        assertEquals(Verdict.WEBTOON, detect(manga, 5L))
        pageSize(800, 1440)
        assertEquals(Verdict.PAGED, detect(manga, 5L))
    }

    @Test
    fun `anything that keeps the page from being read leaves the mode unknown`() = runTest(timeout = 30.seconds) {
        pageSize(-1, -1)
        assertEquals(Verdict.UNKNOWN, detect(manga, 5L))

        pageSize(800, 4000)
        coEvery { interceptor.interceptPageRequest(any(), any()) } answers { response(firstArg(), 403) }
        assertEquals(Verdict.UNKNOWN, detect(manga, 5L))
        coEvery { interceptor.interceptPageRequest(any(), any()) } throws IOException()
        assertEquals(Verdict.UNKNOWN, detect(manga, 5L))

        coEvery { repository.getPageUrl(any()) } throws IOException()
        assertEquals(Verdict.UNKNOWN, detect(manga, 5L))
        coEvery { repository.getPages(chapter) } returns emptyList()
        assertEquals(Verdict.UNKNOWN, detect(manga, 5L))
        coEvery { repository.getPages(chapter) } throws IOException()
        assertEquals(Verdict.UNKNOWN, detect(manga, 5L))
    }

    @Test
    fun `pages the reader already has are not requested again`() = runTest(timeout = 30.seconds) {
        pageSize(800, 4000)
        assertEquals(Verdict.WEBTOON, detect(manga, 5L, pages))
        coVerify(exactly = 0) { repository.getPages(any()) }
    }

    @Test
    fun `downloaded pages are measured on the device`() = runTest(timeout = 30.seconds) {
        pageSize(800, 4000)
        every { Uri.parse(any()) } answers {
            val url = firstArg<String>()
            mockk { every { scheme } returns url.substringBefore(':') }
        }
        val image = ByteArray(1)
        every { contentResolver.openInputStream(any()) } answers { image.inputStream() }
        mockkObject(ContentZipArchive.Companion)
        try {
            every { ContentZipArchive.openEntry(contentResolver, any()) } answers { image.inputStream() }
            for (url in listOf("content://books/7/1.jpg", "content+zip://books/7.cbz#1.jpg")) {
                val page = ContentPage(id = 1L, url = url, preview = null, source = source)
                assertEquals(Verdict.WEBTOON, detect(manga, null, listOf(page)), url)
            }
            // A PDF has no image to measure; that is no reason to go online for one.
            val pdf = ContentPage(id = 1L, url = "file+pdf:///7.pdf#0", preview = null, source = source)
            assertEquals(Verdict.UNKNOWN, detect(manga, null, listOf(pdf)))
        } finally {
            unmockkObject(ContentZipArchive.Companion)
        }
        coVerify(exactly = 0) { repository.getPages(any()) }
        coVerify(exactly = 0) { repository.getPageUrl(any()) }
        coVerify(exactly = 0) { interceptor.interceptPageRequest(any(), any()) }
    }

    @Test
    fun `cancellation is not turned into a result`() = runTest(timeout = 30.seconds) {
        coEvery { repository.getPageUrl(any()) } throws CancellationException()
        assertThrows<CancellationException> { detect(manga, 5L) }

        // An HTTP client may report the cancelled call as an IOException.
        val started = CompletableDeferred<Unit>()
        coEvery { repository.getPageUrl(any()) } coAnswers {
            started.complete(Unit)
            try {
                awaitCancellation()
            } catch (e: CancellationException) {
                throw IOException("Canceled", e)
            }
        }
        var result: Verdict? = null
        val job = async { result = detect(manga, 5L) }
        started.await()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertEquals(null, result)
    }

    private fun pageSize(width: Int, height: Int) {
        every { BitmapFactory.decodeStream(any(), any(), any()) } answers {
            thirdArg<BitmapFactory.Options>().run {
                outWidth = width
                outHeight = height
            }
            null
        }
    }

    private fun response(request: Request, code: Int) = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("")
        .body(ByteArray(0).toResponseBody())
        .build()
}
