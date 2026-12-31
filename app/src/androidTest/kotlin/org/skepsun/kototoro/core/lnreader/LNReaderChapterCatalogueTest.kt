package org.skepsun.kototoro.core.lnreader

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.db.entity.JsonSourceEntity
import org.skepsun.kototoro.core.db.entity.JsonSourceType
import org.skepsun.kototoro.core.jsonsource.JsonContentSource
import org.skepsun.kototoro.core.source.SourceRateLimitException
import org.skepsun.kototoro.lnreader.LNReaderChapterCatalogueException
import org.skepsun.kototoro.lnreader.LNReaderIds

/** Exercises the actual Android repository and QuickJS engine; all requests are intercepted synthetic fixtures. */
@RunWith(AndroidJUnit4::class)
class LNReaderChapterCatalogueTest {
    @Test
    fun completeCatalogueAndFailuresUseProductionAndroidRepository() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var responseCode = 200
        var chapterJson = """{"chapters":[{"name":"One","path":"chapter/1"},{"name":"Two","path":"chapter/2"}]}"""
        val requests = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            synchronized(requests) { requests += request.url.toString() }
            Response.Builder()
                .request(request).protocol(Protocol.HTTP_1_1)
                .code(responseCode).message("Fixture response")
                .header("Content-Type", "application/json")
                .header("Retry-After", "9")
                .body(chapterJson.toResponseBody())
                .build()
        }.build()
        val code = """
            exports.default = {
                async popularNovels() { return [{ name: 'Novel', path: 'novel' }]; },
                async parseNovel(path) {
                    return { name: 'Novel', path, totalPages: 2, chapters: [
                        { name: 'One', path: 'chapter/1' }
                    ] };
                },
                async parsePage(path, page) {
                    if (page !== '2') throw new Error('expected page string 2');
                    const r = await fetch('https://fixture.invalid/' + page);
                    return JSON.parse(await r.text());
                }
            };
        """.trimIndent()
        val source = JsonContentSource(JsonSourceEntity(
            "LNREADER_CATALOGUE_TEST", "Fixture", JsonSourceType.LNREADER, code, createdAt = 0, updatedAt = 0,
        ))
        val repository = LNReaderContentRepository(source, context, http)
        val novel = repository.getList(0, null, null).single()
        val complete = repository.getDetails(novel)
        // Overlapping path in the second page is omitted, but the second chapter keeps its historical raw index.
        assertEquals(listOf("One", "Two"), complete.chapters?.map { it.title })
        assertEquals(listOf(LNReaderIds.chapterId("chapter/1", 0), LNReaderIds.chapterId("chapter/2", 2)), complete.chapters?.map { it.id })
        assertEquals(listOf("https://fixture.invalid/2"), requests)

        chapterJson = """{"invalid":true}"""
        val malformed = runCatching { repository.getDetails(complete) }.exceptionOrNull()
        assertTrue(malformed is LNReaderChapterCatalogueException)
        assertEquals(2, complete.chapters?.size)

        // A plugin can swallow an HTTP failure and return []: that is not a verified empty page.
        responseCode = 500
        chapterJson = """{"chapters":[]}"""
        val beforeOffline = requests.size
        val failed = runCatching { repository.getDetails(complete) }.exceptionOrNull()
        assertTrue(failed is LNReaderChapterCatalogueException)
        assertEquals(beforeOffline + 3, requests.size)
        assertEquals(2, complete.chapters?.size)

        responseCode = 429
        chapterJson = """{"chapters":[]}"""
        val before = requests.size
        val limited = runCatching { repository.getDetails(complete) }.exceptionOrNull()
        assertTrue(limited is SourceRateLimitException)
        assertEquals(9000L, (limited as SourceRateLimitException).retryAfterMillis)
        assertEquals(before + 1, requests.size)
        assertEquals(2, complete.chapters?.size)
    }
}
