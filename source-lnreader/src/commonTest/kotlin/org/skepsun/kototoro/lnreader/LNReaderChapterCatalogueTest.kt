package org.skepsun.kototoro.lnreader

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.skepsun.kototoro.core.source.SourceChallengeException
import org.skepsun.kototoro.core.source.SourceDetailsFetchMode
import org.skepsun.kototoro.core.source.SourceRateLimitException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LNReaderChapterCatalogueTest {
    private fun chapter(path: String, page: String? = null) = LNReaderChapter(path, path, page = page)

    @Test
    fun firstPageIsKeptAndLaterPagesUseNumericStringsAndRawIdentityIndices() = runBlockingTest {
        val first = listOf(chapter("a"), chapter("b"), chapter("b"))
        val pages = mutableListOf<String>()
        val catalogue = collectLNReaderChapterPages(
            LNReaderNovelDetails("Novel", "novel", chapters = first, totalPages = 3), pause = {},
        ) { page ->
            pages += page
            if (page == "2") listOf(chapter("b"), chapter("c")) else listOf(chapter("d"))
        }
        assertEquals(listOf("2", "3"), pages)
        assertEquals(listOf("a", "b", "b", "c", "d"), catalogue.map { it.value.path })
        assertEquals(listOf(0, 1, 2, 4, 5), catalogue.map { it.index })
        assertEquals(LNReaderIds.chapterId("c", 4), LNReaderIds.chapterId(catalogue[3].value.path, catalogue[3].index))
    }

    @Test
    fun legacyEmptyFirstPageLoadsOneAndValidEmptyPageDoesNotStopLaterPages() = runBlockingTest {
        val pages = mutableListOf<String>()
        val chapters = collectLNReaderChapterPages(
            LNReaderNovelDetails("Novel", "novel", totalPages = 3), pause = {},
        ) { page ->
            pages += page
            if (page == "2") emptyList() else listOf(chapter(page))
        }
        assertEquals(listOf("1", "2", "3"), pages)
        assertEquals(listOf("1", "3"), chapters.map { it.value.path })
        assertEquals(listOf(0, 1), chapters.map { it.index })
    }

    @Test
    fun repeatedPageFailsInsteadOfReturningPartialResult() = runBlockingTest {
        val pages = mutableListOf<String>()
        assertFailsWith<LNReaderChapterCatalogueException> {
            collectLNReaderChapterPages(
                LNReaderNovelDetails("Novel", "novel", chapters = listOf(chapter("a")), totalPages = 4), pause = {},
            ) { pages += it; listOf(chapter("a")) }
        }
        assertEquals(listOf("2"), pages)
    }

    @Test
    fun ordinaryFailureRetriesOnlyThatPageWithoutReturningPartialResult() = runBlockingTest {
        val pages = mutableListOf<String>()
        val pauses = mutableListOf<Long>()
        val error = assertFailsWith<LNReaderChapterCatalogueException> {
            collectLNReaderChapterPages(
                LNReaderNovelDetails("Novel", "novel", totalPages = 3), pause = { pauses += it },
            ) { page ->
                pages += page
                if (page == "2") error("offline")
                listOf(chapter(page))
            }
        }
        assertTrue(error.message.orEmpty().contains("2/3"))
        assertEquals(listOf("1", "2", "2", "2"), pages)
        assertEquals(listOf(300L, 1000L, 2000L), pauses)
    }

    @Test
    fun cancellationChallengeAndRateLimitAreNeverRetried() = runBlockingTest {
        for (fatal in listOf(CancellationException("cancel"), SourceChallengeException("https://example.test/"), SourceRateLimitException(5000))) {
            val pages = mutableListOf<String>()
            val actual = assertFailsWith<Exception> {
                collectLNReaderChapterPages(
                    LNReaderNovelDetails("Novel", "novel", totalPages = 3), pause = {},
                ) { page ->
                    pages += page
                    if (page == "2") throw fatal
                    listOf(chapter(page))
                }
            }
            assertEquals(fatal::class, actual::class)
            assertEquals(fatal.message, actual.message)
            assertEquals(listOf("1", "2"), pages)
        }
    }

    @Test
    fun aggregateDeadlineFailsRatherThanReturningAlreadyFetchedPages() = runTest {
        val pages = mutableListOf<String>()
        val error = assertFailsWith<LNReaderChapterCatalogueException> {
            collectLNReaderChapterPages(
                LNReaderNovelDetails("Novel", "novel", totalPages = 3), pause = {},
            ) { page ->
                pages += page
                delay(100_000)
                listOf(chapter(page))
            }
        }
        assertTrue(error.message.orEmpty().contains("180 seconds"))
        assertEquals(listOf("1", "2"), pages)
    }

    @Test
    fun unpagedVolumeLabelsAreNotCursorsAndOpaquePageTokensReachPluginUnchanged() = runBlockingTest {
        val pluginCode = """
            exports.default = {
                async parseNovel(path) {
                    return { name: 'Novel', path, chapters: [
                        { name: 'a', path: 'a', page: 'Volume 1' }, { name: 'b', path: 'b', page: 'Volume 2' }
                    ] };
                },
                async parsePage(path, page) {
                    if (typeof page !== 'string') throw new Error('page must be a string');
                    return { chapters: [{ name: page, path: path }] };
                }
            };
        """.trimIndent()
        val context = LNReaderPluginContext.load(createTestEngine(), pluginCode, "fixture", FakeHttp(emptyMap()), InMemoryLNReaderStorage())
        try {
            val details = context.parseNovel("fixture")
            val chapters = collectLNReaderChapterPages(details, pause = {}) { error("Unexpected grouped page fetch") }
            assertEquals(listOf("Volume 1", "Volume 2"), chapters.map { it.value.page })
            val token = "Volume 'II'\n\"\\"
            assertEquals(token, context.parsePage("novel", token).single().name)
            assertEquals("2", context.parsePage("novel", "2").single().name)
        } finally {
            context.close()
        }
    }

    @Test
    fun malformedPageAndInvalidCountAreNotEmptySuccess() = runBlockingTest {
        val pluginCode = """
            exports.default = {
                async parseNovel(path) { return { name: 'Novel', path, totalPages: path, chapters: [] }; },
                async parsePage(path, page) { return JSON.parse(path); }
            };
        """.trimIndent()
        val context = LNReaderPluginContext.load(createTestEngine(), pluginCode, "fixture", FakeHttp(emptyMap()), InMemoryLNReaderStorage())
        try {
            for (bad in listOf("null", "{}", "{\"chapters\":null}", "{\"chapters\":[{\"name\":\"bad\"}]}")) {
                assertFailsWith<LNReaderChapterCatalogueException> { context.parsePage(bad, "2") }
            }
            assertFailsWith<LNReaderChapterCatalogueException> { context.parseNovel("nonsense") }
            assertFailsWith<LNReaderChapterCatalogueException> {
                collectLNReaderChapterPages(context.parseNovel("9000")) { error("No request allowed") }
            }
            assertEquals(emptyList(), context.parsePage("{\"chapters\":[]}", "2"))
        } finally {
            context.close()
        }
    }

    @Test
    fun runtimeReturnsFullCatalogueAndPropagatesMalformedLaterPageDespiteCachedChapters() = runBlockingTest {
        val code = """
            exports.default = {
                async parseNovel(path) {
                    return { name: 'Novel', path, totalPages: 2, chapters: [{ name: 'One', path: 'a' }] };
                },
                async parsePage(path, page) {
                    if (page !== '2') throw new Error('incorrect first-page request');
                    const r = await fetch('https://fixture.test/two');
                    return JSON.parse(await r.text());
                },
                async popularNovels() { return [{ name: 'Novel', path: 'novel' }]; },
            };
        """.trimIndent()
        val plugin = LNReaderInstalledPlugin("JSON_LNREADER_PAGINATION_TEST", "Fixture", code)
        var pageJson = """{"chapters":[{"name":"Two","path":"b"}]}"""
        val http = object : LNReaderHttp {
            override fun decode(bytes: ByteArray, charset: String): String? = null
            override suspend fun execute(request: LNReaderHttpRequest) = LNReaderHttpResponse(
                200, "OK", request.url, listOf("Content-Type" to "application/json"), pageJson.encodeToByteArray(),
            )
        }
        val runtime = LNReaderSourceRuntime(::createTestEngine, http, InMemoryLNReaderStorage(), { listOf(plugin) })
        val novel = runtime.getList(plugin.id, 0, null, null).single()
        val complete = runtime.getDetails(novel, SourceDetailsFetchMode.FORCE_REFRESH)
        assertEquals(listOf("One", "Two"), complete.chapters?.map { it.title })
        assertEquals(listOf(LNReaderIds.chapterId("a", 0), LNReaderIds.chapterId("b", 1)), complete.chapters?.map { it.id })
        pageJson = """{"invalid":true}"""
        assertFailsWith<LNReaderChapterCatalogueException> { runtime.getDetails(complete, SourceDetailsFetchMode.FORCE_REFRESH) }
        assertEquals(2, complete.chapters?.size) // The caller's existing successful snapshot is untouched.
    }

    @Test
    fun swallowedHttpFailureIsNotEmptySuccessButValidFallbackAndLaterEmptyAre() = runBlockingTest {
        val code = """
            exports.default = {
                async parsePage(path, page) {
                    if (page !== '3') await fetch('https://fixture.test/' + page);
                    return { chapters: page === '4' ? [{ name: 'fallback', path: 'f' }] : [] };
                },
            };
        """.trimIndent()
        val http = object : LNReaderHttp {
            override fun decode(bytes: ByteArray, charset: String): String? = null
            override suspend fun execute(request: LNReaderHttpRequest) = LNReaderHttpResponse(
                500, "Fixture failure", request.url, emptyList(), byteArrayOf(),
            )
        }
        val context = LNReaderPluginContext.load(createTestEngine(), code, "fixture", http, InMemoryLNReaderStorage())
        try {
            assertFailsWith<LNReaderJsException> { context.parsePage("novel", "2") }
            assertEquals(emptyList(), context.parsePage("novel", "3")) // Another operation, no stale failure.
            assertEquals("fallback", context.parsePage("novel", "4").single().name)
        } finally {
            context.close()
        }
    }

    @Test
    fun httpRateLimitCaughtByPluginIsStillReportedWithRetryAfter() = runBlockingTest {
        val code = """
            exports.default = {
                async parseNovel(path) {
                    return { name: 'Novel', path, totalPages: 2, chapters: [{ name: 'One', path: 'a' }] };
                },
                async parsePage(path, page) {
                    try { await fetch('https://fixture.test/two'); } catch (_) {}
                    return { chapters: [] };
                },
            };
        """.trimIndent()
        var count = 0
        val http = object : LNReaderHttp {
            override fun decode(bytes: ByteArray, charset: String): String? = null
            override suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse {
                count++
                return LNReaderHttpResponse(429, "Too Many Requests", request.url, listOf("Retry-After" to "7"), byteArrayOf())
            }
        }
        val context = LNReaderPluginContext.load(createTestEngine(), code, "fixture", http, InMemoryLNReaderStorage())
        try {
            val initial = context.parseNovel("novel")
            val error = assertFailsWith<SourceRateLimitException> {
                collectLNReaderChapterPages(initial, pause = {}) { context.parsePage("novel", it) }
            }
            assertEquals(7000L, error.retryAfterMillis)
            assertEquals(1, count)
        } finally {
            context.close()
        }
    }
}
