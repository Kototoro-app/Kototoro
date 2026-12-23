package org.skepsun.kototoro.core.net.subtitle

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class OfficialSubtitleProvidersTest {
    @Test
    fun `OpenSubtitles picks parent ID and file IDs with useful language metadata`() = runBlocking<Unit> {
        fixture { req ->
            assertEquals("api.opensubtitles.com", req.url.host)
            assertEquals("/api/v1/subtitles", req.url.encodedPath)
            assertEquals("42", req.url.parameters["parent_imdb_id"])
            assertNull(req.url.parameters["imdb_id"])
            assertEquals("1", req.url.parameters["season_number"])
            assertEquals("2", req.url.parameters["episode_number"])
            assertEquals("episode", req.url.parameters["type"])
            assertEquals("en,ze,zh-cn,zh-tw", req.url.parameters["languages"])
            assertEquals("mock-app-key", req.headers["Api-Key"])
            assertEquals("Kototoro v2.7", req.headers[HttpHeaders.UserAgent])
            assertNull(req.url.parameters["api_key"])
            json(
                """{"data":[
                    {"attributes":{"language":"zh-cn","release":"WEB","files":[{"file_id":77,"file_name":"ep02.srt"}],
                      "feature_details":{"season_number":1,"episode_number":2}}},
                    {"attributes":{"language":"zh-tw","hearing_impaired":true,"files":[{"file_id":78,"file_name":"ep02.ass"}]}},
                    {"attributes":{"language":"en","machine_translated":false,"files":[{"file_id":79,"file_name":"eng.srt"}]}},
                    {"attributes":{"language":"ze","files":[{"file_id":80,"file_name":"bilingual.vtt"}]}},
                    {"attributes":{"language":"en","files":[{"file_id":81}],
                      "feature_details":{"season_number":2,"episode_number":2}}},
                    {"attributes":{"language":"en","files":[{"file_id":0}]}}
                ]}""",
            )
        }.use { client ->
            val provider = OpenSubtitlesProvider(client, "mock-app-key", "Kototoro v2.7")
            val hits = provider.search(series)
            assertEquals(listOf("77", "78", "79", "80"), hits.map(SubtitleCandidate::id))
            assertEquals(listOf("zh-Hans", "zh-Hant", "en", "zh+en"), hits.map(SubtitleCandidate::language))
            assertNull(hits.first().hearingImpaired)
            assertEquals(true, hits[1].hearingImpaired)
            assertEquals(false, hits[2].machineTranslated)
        }
    }

    @Test
    fun `OpenSubtitles obtains ephemeral lease and does not send credentials to file host`() = runBlocking<Unit> {
        fixture { req ->
            when (req.url.host) {
                "api.opensubtitles.com" -> {
                    assertEquals(HttpMethod.Post, req.method)
                    assertEquals("/api/v1/download", req.url.encodedPath)
                    assertEquals("Bearer mock-user-jwt", req.headers[HttpHeaders.Authorization])
                    assertEquals("""{"file_id":77,"sub_format":"srt"}""", (req.body as OutgoingContent.ByteArrayContent).bytes().decodeToString())
                    json("""{"link":"https://www.opensubtitles.com/download/ephemeral","file_name":"Episode 2.srt"}""")
                }
                "www.opensubtitles.com" -> {
                    assertPrivateHeadersAbsent(req)
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://s9.osdb.link/file.srt"))
                }
                "s9.osdb.link" -> {
                    assertPrivateHeadersAbsent(req)
                    respond(SRT)
                }
                else -> error("Unexpected host")
            }
        }.use { client ->
            val provider = OpenSubtitlesProvider(client, "mock-app-key", "Kototoro v2.7", "mock-user-jwt")
            val asset = provider.download(SubtitleCandidate(SubtitleProviderId.OPENSUBTITLES, "77", "Movie"))
            assertEquals("Episode 2.srt", asset.fileName)
            assertEquals(SRT, asset.bytes.decodeToString())
        }
    }

    @Test
    fun `ASSRT exposes the exact named file inside a season pack`() = runBlocking<Unit> {
        fixture { req ->
            when (req.url.encodedPath) {
                "/v1/sub/search" -> {
                    assertEquals("Bearer mock-assrt-token", req.headers[HttpHeaders.Authorization])
                    assertEquals("示例剧 S01E02", req.url.parameters["q"])
                    assertEquals("1", req.url.parameters["filelist"])
                    json(
                        """{"status":0,"sub":{"subs":[{"id":77,"native_name":"示例剧","videoname":"Release",
                            "lang":{"langlist":{"langchs":true,"langeng":true,"langdou":true}},
                            "filelist":[{"f":"Show.S01E01.chs.srt"},{"f":"Show.S01E02.cht.srt"},
                                        {"f":"Show.S01E02.eng.vtt"},{"f":"Show.S01E02.chs.eng.srt"},
                                        {"f":"Show.S01E02.unspecified.srt"},{"f":"Show.S01E02.ass"},{"f":"Show.S01E02.exe"}]}]}}""",
                    )
                }
                "/v1/sub/detail" -> {
                    assertEquals("77", req.url.parameters["id"])
                    json(
                        """{"status":0,"sub":{"subs":[{"id":77,
                            "filelist":[{"f":"Show.S01E02.eng.vtt","url":"https://file0.assrt.net/wrong"},
                                        {"f":"Show.S01E02.cht.srt","url":"http://file0.assrt.net/chosen"}]}]}}""",
                    )
                }
                "/chosen" -> {
                    assertEquals("https", req.url.protocol.name)
                    assertPrivateHeadersAbsent(req)
                    respond(SRT)
                }
                else -> error("Unexpected subtitle request")
            }
        }.use { client ->
            val provider = AssrtSubtitleProvider(client, "mock-assrt-token")
            val hits = provider.search(series)
            assertEquals(listOf("zh-Hant", "en", "zh+en", null, null), hits.map(SubtitleCandidate::language))
            assertEquals(listOf(2, 2, 2, 2, 2), hits.map(SubtitleCandidate::episode))
            assertNull(hits.first().machineTranslated)
            assertEquals("Show.S01E02.cht.srt", provider.download(hits.first()).fileName)
        }
    }

    @Test
    fun `ASSRT downloads a verified standalone subtitle without reading an archive`() = runBlocking<Unit> {
        fixture { req ->
            when (req.url.encodedPath) {
                "/v1/sub/search" -> json(
                    """{"status":0,"sub":{"subs":[{"id":78,"native_name":"电影","subtype":"Subrip(srt)",
                        "lang":{"langlist":{"langchs":true}},"vote_machine_translate":5}]}}""",
                )
                "/v1/sub/detail" -> json(
                    """{"status":0,"sub":{"subs":[{"id":78,"filename":"movie.srt","url":"https://file0.assrt.net/plain"}]}}""",
                )
                "/plain" -> respond(SRT)
                else -> error("Unexpected subtitle request")
            }
        }.use { client ->
            val provider = AssrtSubtitleProvider(client, "mock-assrt-token")
            val hit = provider.search(SubtitleSearchQuery("示例电影", SubtitleMediaKind.MOVIE)).single()
            assertEquals("zh-Hans", hit.language)
            assertEquals(true, hit.machineTranslated)
            assertEquals(SRT, provider.download(hit).bytes.decodeToString())
        }
    }

    @Test
    fun `SubDL chooses explicit file not archive first and restores correct language`() = runBlocking<Unit> {
        fixture { req ->
            when (req.url.encodedPath) {
                "/api/v2/subtitles/search" -> {
                    assertEquals("Bearer mock-subdl-key", req.headers[HttpHeaders.Authorization])
                    assertEquals("tv", req.url.parameters["type"])
                    assertEquals("tt0000042", req.url.parameters["imdb_id"])
                    assertEquals("1", req.url.parameters["season"])
                    assertEquals("2", req.url.parameters["episode"])
                    assertEquals("en,zh-hans,zh-hant", req.url.parameters["languages"])
                    assertEquals("1", req.url.parameters["unpack"])
                    json(
                        """{"status":true,"subtitles":[{"n_id":"pack","release_name":"Season Pack","language":"ZH-HANS",
                              "unpack_files":[
                                {"file_n_id":"first","name":"Episode One.srt","season":1,"episode":1,"url":"/subtitle/pack/first"},
                                {"file_n_id":"chosen","name":"Episode Two.srt","season":1,"episode":2,
                                 "language":"ZH-HANT","hi":false,"url":"/subtitle/pack/chosen"},
                                {"file_n_id":"unknown","name":"Unnumbered.srt","url":"/subtitle/pack/unknown"},
                                {"file_n_id":"remote","name":"Episode 2.srt","episode":2,"url":"https://evil.example/subtitle/x"}
                              ]},{"n_id":"archive-only","url":"/subtitle/unknown.zip"}]}""",
                    )
                }
                "/subtitle/pack/chosen" -> {
                    assertEquals("dl.subdl.com", req.url.host)
                    assertPrivateHeadersAbsent(req)
                    respond(SRT)
                }
                else -> error("Unexpected request")
            }
        }.use { client ->
            val provider = SubDlSubtitleProvider(client, "mock-subdl-key")
            val hit = provider.search(series).single()
            assertEquals("pack:chosen", hit.id)
            assertEquals("zh-Hant", hit.language)
            assertEquals(false, hit.hearingImpaired)
            assertEquals("Episode Two.srt", provider.download(hit).fileName)
            assertFalse(hit.toString().contains("/subtitle/pack/chosen"))
        }
    }

    @Test
    fun `missing JSON results differs from an empty result`() = runBlocking<Unit> {
        fixture { json("""{"data":[]}""") }.use { client ->
            assertEquals(emptyList<SubtitleCandidate>(), OpenSubtitlesProvider(client, "mock", "Kototoro v2.7").search(series))
        }
        fixture { json("""{"status":true,"subtitles":[]}""") }.use { client ->
            assertEquals(emptyList<SubtitleCandidate>(), SubDlSubtitleProvider(client, "mock").search(series))
        }
        fixture { json("""{"unexpected":[]}""") }.use { client ->
            assertProviderError(SubtitleProviderFailure.INVALID_RESPONSE) {
                OpenSubtitlesProvider(client, "mock", "Kototoro v2.7").search(series)
            }
        }
    }

    @Test
    fun `series title search supports zero-index specials and excludes returned movie results`() = runBlocking<Unit> {
        val special = SubtitleSearchQuery("Example Show", SubtitleMediaKind.SERIES, season = 0, episode = 0)
        fixture { req ->
            assertEquals("episode", req.url.parameters["type"])
            assertEquals("example show", req.url.parameters["query"])
            assertEquals("0", req.url.parameters["season_number"])
            assertEquals("0", req.url.parameters["episode_number"])
            json("""{"data":[
                {"attributes":{"feature_details":{"feature_type":"Movie"},"files":[{"file_id":77,"file_name":"Film.srt"}]}},
                {"attributes":{"feature_details":{"feature_type":"Episode","season_number":0,"episode_number":0},
                  "files":[{"file_id":78,"file_name":"Special.ass"}]}}
            ]}""")
        }.use { client ->
            val hit = OpenSubtitlesProvider(client, "mock", "Kototoro v2.7").search(special).single()
            assertEquals(0, hit.episode)
            assertEquals("Special.srt", hit.fileName)
        }
        fixture { req ->
            assertEquals("0", req.url.parameters["season"])
            assertEquals("0", req.url.parameters["episode"])
            json("""{"status":true,"subtitles":[]}""")
        }.use { assertEquals(emptyList<SubtitleCandidate>(), SubDlSubtitleProvider(it, "mock").search(special)) }
        fixture { req ->
            assertEquals("Example Show S00E00", req.url.parameters["q"])
            json("""{"status":0,"sub":{"subs":[]}}""")
        }.use { assertEquals(emptyList<SubtitleCandidate>(), AssrtSubtitleProvider(it, "mock").search(special)) }
    }

    @Test
    fun `temporary file forbidden is not reported as an invalid account token`() = runBlocking<Unit> {
        fixture { req ->
            when (req.url.host) {
                "api.opensubtitles.com" -> json("""{"link":"https://www.opensubtitles.com/file1","file_name":"movie.srt"}""")
                "www.opensubtitles.com" -> respond("", HttpStatusCode.Forbidden)
                else -> error("Unexpected host")
            }
        }.use { client ->
            assertProviderError(SubtitleProviderFailure.NOT_FOUND) {
                OpenSubtitlesProvider(client, "mock", "Kototoro v2.7")
                    .download(SubtitleCandidate(SubtitleProviderId.OPENSUBTITLES, "77", "Movie"))
            }
        }
    }

    @Test
    fun `OpenSubtitles compares series IDs against parent rather than episode IDs`() = runBlocking<Unit> {
        fixture {
            json("""{"data":[
                {"attributes":{"feature_details":{"feature_type":"Episode","parent_imdb_id":99,"parent_tmdb_id":7},
                  "files":[{"file_id":1,"file_name":"Wrong IMDb.srt"}]}},
                {"attributes":{"feature_details":{"feature_type":"Episode","parent_imdb_id":42,"parent_tmdb_id":8},
                  "files":[{"file_id":2,"file_name":"Wrong TMDB.srt"}]}},
                {"attributes":{"feature_details":{"feature_type":"Episode","imdb_id":91,"tmdb_id":92,
                  "parent_imdb_id":42,"parent_tmdb_id":7},"files":[{"file_id":3,"file_name":"Match.srt"}]}},
                {"attributes":{"feature_details":{"feature_type":"Episode","imdb_id":91,"tmdb_id":92},
                  "files":[{"file_id":4,"file_name":"Unknown parent.srt"}]}}
            ]}""")
        }.use { client ->
            val hits = OpenSubtitlesProvider(client, "mock", "Kototoro v2.7").search(series.copy(tmdbId = 7))
            assertEquals(listOf("3", "4"), hits.map(SubtitleCandidate::id))
        }
    }

    @Test
    fun `SubDL checks explicit identity only when title metadata is unambiguous`() = runBlocking<Unit> {
        for ((titles, expected) in listOf(
            """[{"imdb_id":"tt0000043","type":"tv"}]""" to 0,
            """[{"imdb_id":"tt0000042","tmdb_id":8,"type":"tv"}]""" to 0,
            """[{"imdb_id":"tt0000042","type":"movie"}]""" to 0,
            """[{"imdb_id":"tt0000042","type":"tv"}]""" to 1,
            """[{"type":"tv"}]""" to 1,
            """[{"imdb_id":"tt0000043","type":"tv"},{"imdb_id":"tt0000042","type":"tv"}]""" to 1,
        )) {
            fixture {
                json("""{"status":true,"results":$titles,"subtitles":[{"n_id":"item","unpack_files":[
                    {"file_n_id":"file","name":"Show.S01E02.srt","url":"/subtitle/item/file"}
                ]}]}""")
            }.use { client ->
                val hits = SubDlSubtitleProvider(client, "mock").search(series.copy(tmdbId = 7))
                assertEquals(expected, hits.size)
            }
        }
    }

    @Test
    fun `quota and authentication failures produce safe typed errors`() = runBlocking<Unit> {
        fixture { respond("upstream secret", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "30")) }
            .use { client ->
                val error = assertProviderError(SubtitleProviderFailure.RATE_LIMIT) {
                    OpenSubtitlesProvider(client, "mock", "Kototoro v2.7").search(series)
                }
                assertEquals(30L, error.retryAfterSeconds)
                assertFalse(error.toString().contains("upstream secret"))
                assertNull(error.cause)
            }
        fixture { json("""{"status":30900}""", HttpStatusCode.InternalServerError) }.use { client ->
            assertProviderError(SubtitleProviderFailure.RATE_LIMIT) {
                AssrtSubtitleProvider(client, "mock").search(series)
            }
        }
        fixture { respond("unknown key", HttpStatusCode.Unauthorized) }.use { client ->
            assertProviderError(SubtitleProviderFailure.AUTHENTICATION) {
                SubDlSubtitleProvider(client, "mock").search(series)
            }
        }
    }

    @Test
    fun `provider blocks cross-host authentication redirects before following them`() = runBlocking<Unit> {
        var requests = 0
        fixture { req ->
            requests++
            assertEquals("api.subdl.com", req.url.host)
            respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "https://example.com/"))
        }.use { client ->
            assertProviderError(SubtitleProviderFailure.INVALID_RESPONSE) { SubDlSubtitleProvider(client, "mock").search(series) }
        }
        assertEquals(1, requests)
    }

    @Test
    fun `provider blocks cross-domain and downgrade file redirects before following them`() = runBlocking<Unit> {
        for (destination in listOf("https://www.opensubtitles.com.evil.example/file", "http://www.opensubtitles.com/file2")) {
            var requests = 0
            fixture { req ->
                requests++
                when (req.url.host) {
                    "api.opensubtitles.com" -> json(
                        """{"link":"https://www.opensubtitles.com/file1","file_name":"movie.srt"}""",
                    )
                    "www.opensubtitles.com" -> {
                        assertPrivateHeadersAbsent(req)
                        respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, destination))
                    }
                    else -> error("Unexpected host")
                }
            }.use { client ->
                assertProviderError(SubtitleProviderFailure.INVALID_RESPONSE) {
                    OpenSubtitlesProvider(client, "mock", "Kototoro v2.7")
                        .download(SubtitleCandidate(SubtitleProviderId.OPENSUBTITLES, "77", "Movie"))
                }
            }
            assertEquals(2, requests)
        }
    }

    @Test
    fun `unbounded-body download stops at size limit without content length`() = runBlocking<Unit> {
        fixture {
            respond(ByteReadChannel(ByteArray(8 * 1024 * 1024 + 1)))
        }.use { client ->
            val provider = SubDlSubtitleProvider(client, "mock")
            assertProviderError(SubtitleProviderFailure.OVERSIZE) {
                provider.download(
                    SubtitleCandidate(SubtitleProviderId.SUBDL, "item:file", "Movie", fileName = "test.srt",
                        downloadHandle = "/subtitle/item/file"),
                )
            }
        }
    }

    private val series = SubtitleSearchQuery(
        title = "示例剧",
        kind = SubtitleMediaKind.SERIES,
        imdbId = "tt0000042",
        season = 1,
        episode = 2,
        languages = listOf("zh-Hans", "zh-Hant", "en", "zh+en"),
    )

    private fun fixture(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        HttpClient(MockEngine(handler)) {
            expectSuccess = false
            followRedirects = false
        }

    private fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

    private fun assertPrivateHeadersAbsent(request: HttpRequestData) {
        assertNull(request.headers[HttpHeaders.Authorization])
        assertNull(request.headers[HttpHeaders.Cookie])
        assertNull(request.headers[HttpHeaders.Referrer])
        assertNull(request.headers["Api-Key"])
        assertNull(request.headers["X-API-Key"])
    }

    private suspend fun assertProviderError(
        reason: SubtitleProviderFailure,
        call: suspend () -> Unit,
    ): SubtitleProviderException = try {
        call()
        error("Expected subtitle provider error")
    } catch (error: SubtitleProviderException) {
        assertEquals(reason, error.reason)
        error
    }

    private companion object {
        const val SRT = "1\n00:00:01,000 --> 00:00:02,000\n示例 Example\n"
    }
}
