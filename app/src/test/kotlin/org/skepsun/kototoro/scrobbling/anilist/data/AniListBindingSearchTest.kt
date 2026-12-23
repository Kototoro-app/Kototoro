package org.skepsun.kototoro.scrobbling.anilist.data

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.model.ContentTypeFamily
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.anilist.domain.AniListScrobbler
import org.skepsun.kototoro.scrobbling.common.data.ScrobblerStorage
import org.skepsun.kototoro.scrobbling.common.ui.selector.bindingContentKind

class AniListBindingSearchTest {
    private val queries = mutableListOf<String>()
    private val manga = media(1, "MANGA", "MANGA")
    private val novel = media(2, "MANGA", "NOVEL")
    private val anime = media(3, "ANIME", "TV")

    private val storage = mockk<ScrobblerStorage>().also { every { it.accessToken } returns null }
    private val context = mockk<Context>().also { every { it.getString(any()) } returns "fixture" }
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val buffer = Buffer()
        checkNotNull(request.body).writeTo(buffer)
        val query = JSONObject(buffer.readUtf8()).getString("query")
        queries.add(query)
        val body = when {
            "Media(id: 2)" in query -> """{"data":{"Media":$novel}}"""
            "Media(id: 1)" in query -> """{"data":{"Media":$manga}}"""
            "type: ANIME" in query -> """{"data":{"Page":{"media":[$anime]}}}"""
            "type: MANGA" in query && "format: NOVEL" in query -> """{"data":{"Page":{"media":[$novel]}}}"""
            else -> """{"data":{"Page":{"media":[$manga,$novel]}}}"""
        }
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("Fixture")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
    }.build()
    private val repository = AniListRepository(context, client, storage, mockk(), mockk())
    private val scrobbler = AniListScrobbler(repository, mockk(), mockk())

    @Test
    fun `novel binding asks for novel format so a same-name manga cannot outrank it`() = runBlocking {
        val results = scrobbler.findBindingCandidates("Shared title", 10, ContentTypeFamily.NOVEL)
        assertEquals(listOf(2L), results.map { it.id })
        assertEquals("NOVEL", results.single().mediaType)
        assertTrue("type: MANGA" in queries.single())
        assertTrue("format: NOVEL" in queries.single())
        assertTrue("Page(page: 2," in queries.single())
    }

    @Test
    fun `existing manga and anime queries keep their behavior`() = runBlocking {
        assertEquals(listOf(1L, 2L), scrobbler.findBindingCandidates("Shared title", 0, ContentTypeFamily.MANGA).map { it.id })
        assertFalse("format:" in queries.single())
        assertEquals(listOf(3L), scrobbler.findBindingCandidates("Shared title", 0, ContentTypeFamily.VIDEO).map { it.id })
        assertTrue("type: ANIME" in queries.last())
    }

    @Test
    fun `related and recommended works retain labelled titles independently of matching names`() = runBlocking {
        val details = repository.getContentInfo(1)
        val related = details.relatedWorks.single()
        assertEquals("Related", related.title)
        assertEquals("English", related.titleVariants["en"])
        val recommendation = details.recommendations.single()
        assertEquals("Recommended", recommendation.title)
        assertEquals(mapOf("native" to "原作"), recommendation.titleVariants)
    }

    @Test
    fun `novel detail keeps novel identity even though AniList calls the broad type manga`() = runBlocking {
        assertEquals(ContentType.NOVEL, repository.getContentInfo(2).contentType)
        assertEquals(ContentType.MANGA, repository.getContentInfo(1).contentType)
    }

    @Test
    fun `binding selector distinguishes novel sources and EPUB without relabeling comic html routes`() {
        assertEquals(ContentTypeFamily.NOVEL, work(ContentType.NOVEL, "/series/2").bindingContentKind())
        assertEquals(ContentTypeFamily.NOVEL, work(ContentType.HENTAI_NOVEL, "/series/3").bindingContentKind())
        assertEquals(ContentTypeFamily.NOVEL, work(ContentType.OTHER, "file:///book.epub").bindingContentKind())
        assertEquals(ContentTypeFamily.MANGA, work(ContentType.MANGA, "/reader/1.html").bindingContentKind())
        assertEquals(ContentTypeFamily.VIDEO, work(ContentType.OTHER, "file:///movie.mp4").bindingContentKind())
    }

    private fun work(type: ContentType, location: String) = Content(
        id = 123,
        title = "Shared title",
        altTitles = emptySet(),
        url = location,
        publicUrl = location,
        rating = 0f,
        contentRating = null,
        coverUrl = null,
        tags = emptySet(),
        state = null,
        authors = emptySet(),
        source = object : ContentSource {
            override val name = "fixture"
            override val locale = ""
            override val contentType = type
        },
    )

    private fun media(id: Int, type: String, format: String): String = """
        {"id":$id,"type":"$type","format":"$format","title":{"userPreferred":"Shared title"},
          "relations":{"edges":[{"node":{"id":4,"title":{"userPreferred":"Related","english":"English"}}}]},
          "recommendations":{"nodes":[{"mediaRecommendation":{
            "id":5,"title":{"userPreferred":"Recommended","native":"原作"}
          }}]},
          "coverImage":{},"siteUrl":"https://anilist.co/manga/$id","chapters":12}
    """.trimIndent()
}
