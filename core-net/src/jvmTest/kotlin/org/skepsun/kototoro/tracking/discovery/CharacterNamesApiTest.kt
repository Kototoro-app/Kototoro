package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CharacterNamesApiTest {
    private val requests = mutableListOf<String>()

    /** Answers by the start of the address; anything else is missing. */
    private suspend fun load(
        site: PublicTrackingSite,
        answers: Map<String, String>,
        bangumiApiUrl: String = CharacterNamesApi.BANGUMI_API,
    ): List<CharacterName> {
        val client = HttpClient(MockEngine { request ->
            val url = request.url.toString()
            requests += url + " " + request.body.toByteArray().decodeToString()
            val answer = answers.entries.firstOrNull { url.startsWith(it.key) }?.value
                ?: return@MockEngine respondError(HttpStatusCode.NotFound)
            respond(answer, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        return client.use { CharacterNamesApi(it).load(CharacterNamesSource(site, 7), false, bangumiApiUrl) }
    }

    private val shikimori = "https://shikimori.io/api/graphql" to """{"data":{"mangas":[{"characterRoles":[
        {"character":{"name":"Yuuki Wakura","russian":"Юки Вакура","japanese":"和倉 優希"}},
        {"character":{"name":"Nameless","russian":null,"japanese":null}}]}]}}"""
    private val fromShikimori = listOf(CharacterName("和倉 優希", latin = "Yuuki Wakura", russian = "Юки Вакура"))

    @Test
    fun `Bangumi names come with their Chinese translation`() = runTest {
        val names = load(PublicTrackingSite.BANGUMI, mapOf("https://next.bgm.tv/p1/subjects/7/characters" to
            """{"total":2,"data":[{"character":{"name":"月夜野ベル","nameCN":"月夜野贝儿"}},{"character":{"name":"伏摩","nameCN":""}}]}"""))
        assertEquals(listOf(CharacterName("月夜野ベル", chinese = "月夜野贝儿"), CharacterName("伏摩")), names)
        assertEquals(1, requests.size)
    }

    @Test
    fun `a Bangumi mirror is asked for each character and never bypassed`() = runTest {
        val names = load(PublicTrackingSite.BANGUMI, mapOf(
            "https://mirror.invalid/v0/subjects/7/characters" to """[{"id":1,"name":"ベル"},{"id":2,"name":"若雲"}]""",
            "https://mirror.invalid/v0/characters/1" to """{"infobox":[{"key":"简体中文名","value":"贝儿"},{"key":"别名","value":[]}]}""",
        ), "https://mirror.invalid/")
        assertEquals(listOf(CharacterName("ベル", chinese = "贝儿"), CharacterName("若雲")), names)
        assertTrue(requests.all { it.startsWith("https://mirror.invalid/") })
    }

    @Test
    fun `MyAnimeList and Shikimori share their numbers`() = runTest {
        assertEquals(fromShikimori, load(PublicTrackingSite.MAL, mapOf(shikimori)))
        assertEquals(fromShikimori, load(PublicTrackingSite.SHIKIMORI, mapOf(shikimori)))
        assertTrue(requests.all { "ids: \\\"7\\\"" in it })
    }

    @Test
    fun `AniList is read page by page`() = runTest {
        val names = load(PublicTrackingSite.ANILIST, mapOf("https://graphql.anilist.co" to
            """{"data":{"Media":{"characters":{"pageInfo":{"hasNextPage":false},"nodes":[
                {"name":{"full":"Kyouka Uzen","native":"羽前京香"}},{"name":{"full":"Someone","native":null}}]}}}}"""))
        assertEquals(listOf(CharacterName("羽前京香", latin = "Kyouka Uzen")), names)
    }

    @Test
    fun `Kitsu and MangaBaka lead to the same work elsewhere`() = runTest {
        assertEquals(fromShikimori, load(PublicTrackingSite.KITSU, mapOf(shikimori,
            "https://kitsu.io/api/edge/manga/7/mappings" to
                """{"data":[{"attributes":{"externalSite":"myanimelist/manga","externalId":"116880"}}]}""")))
        assertEquals(fromShikimori, load(PublicTrackingSite.MANGABAKA, mapOf(shikimori,
            "https://api.mangabaka.org/v2/series/7" to """{"data":{"source":{"my_anime_list":{"id":116880}}}}""")))
        assertEquals(2, requests.count { "ids: \\\"116880\\\"" in it })
    }
}
