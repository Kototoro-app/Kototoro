package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TrackingEntityPublicProvidersTest {
    @Test
    fun `Shikimori character and people use separate numeric routes with profile credits`() = runTest {
        HttpClient(MockEngine { request ->
            assertEquals("shikimori.io", request.url.host)
            when (request.url.encodedPath) {
                "/api/characters/11" -> respond("""{"id":11,"name":"Character","japanese":"キャラクター",
                    "description":"Text [spoiler]Hidden[/spoiler]", "seyu":[{"id":11,"name":"Actor"}],
                    "animes":[{"id":5,"name":"Animated work"}],"mangas":[{"id":7,"name":"Novel","kind":"light_novel"}]}""")
                "/api/people/11" -> respond("""{"id":11,"name":"Actor","roles":[
                    {"characters":[{"id":11,"name":"Character"}],"animes":[{"id":5,"name":"Animated work"}]}],
                    "works":[{"role":"Director","anime":{"id":5,"name":"Animated work"}}]}""")
                else -> error("Unexpected URL")
            }
        }).use { client ->
            val api = PublicTrackingApi(client)
            val character = requireNotNull(api.entityProfile(PublicTrackingSite.SHIKIMORI, TrackingEntityKind.CHARACTER, 11))
            val person = requireNotNull(api.entityProfile(PublicTrackingSite.SHIKIMORI, TrackingEntityKind.PERSON, 11))
            assertEquals("https://shikimori.io/characters/11", character.identity.url)
            assertEquals("https://shikimori.io/people/11", character.people.single().url)
            assertFalse(character.biography.orEmpty().contains("Hidden"))
            assertEquals(listOf("VIDEO", "NOVEL"), character.works.map { it.item.mediaKind })
            assertEquals("Director · Character", person.works.single().relation)
            assertEquals(character.identity.url, person.people.single().url)
        }
    }

    @Test
    fun `TMDB person credits preserve distinct movie and television IDs and merge roles`() = runTest {
        HttpClient(MockEngine { req ->
            assertEquals("/3/person/15", req.url.encodedPath)
            assertEquals("combined_credits", req.url.parameters["append_to_response"])
            assertEquals("sample-key", req.url.parameters["api_key"])
            respond("""{"id":15,"name":"Actor","biography":"Bio","also_known_as":["Alias","Alias",null],
                "combined_credits":{"cast":[{"id":15,"media_type":"movie","title":"Movie","character":"Role"},
                    {"id":15,"media_type":"tv","name":"Show","character":"Another role"},
                    {"id":17,"media_type":"person","name":"Not a work"}],
                    "crew":[{"id":15,"media_type":"movie","title":"Movie","job":"Director"}]}}""")
        }).use { client ->
            val api = PublicTrackingApi(client, mapOf(9 to "sample-key"))
            assertNull(api.entityProfile(PublicTrackingSite.TMDB, TrackingEntityKind.CHARACTER, 15))
            val profile = requireNotNull(api.entityProfile(PublicTrackingSite.TMDB, TrackingEntityKind.PERSON, 15))
            assertEquals("https://www.themoviedb.org/person/15", profile.identity.url)
            assertEquals(listOf("Alias"), profile.aliases)
            assertEquals(listOf(30L, 31L), profile.works.map { it.item.remoteId })
            assertEquals(listOf("movie", "tv"), profile.works.map { it.item.remoteType })
            assertEquals("Role · Director", profile.works[0].relation)
        }
    }

    @Test
    fun `MAL through Jikan retains character rails when optional staff rate limits`() = runTest {
        HttpClient(MockEngine { req ->
            assertEquals("api.jikan.moe", req.url.host)
            when (req.url.encodedPath) {
                "/v4/anime/201/characters" -> respond("""{"data":[{"role":"Main",
                    "character":{"mal_id":7,"name":"Character"},
                    "voice_actors":[{"person":{"mal_id":7,"name":"Actor"},"language":"Japanese"}]}]}""")
                "/v4/anime/201/staff" -> respond("too many requests", HttpStatusCode.TooManyRequests)
                "/v4/people/7/full" -> respond("""{"data":{"mal_id":7,"name":"Actor","about":"Biography",
                    "voices":[{"role":"Main","anime":{"mal_id":201,"title":"Show"},
                    "character":{"mal_id":7,"name":"Character"}}]}}""")
                else -> error("Unexpected Jikan endpoint")
            }
        }).use { client ->
            val api = PublicTrackingApi(client)
            val rails = api.entityRails(PublicTrackingSite.MAL, 201, "VIDEO")
            assertTrue(rails.staff.isEmpty())
            val cast = rails.characters.single()
            assertEquals("https://myanimelist.net/character/7", cast.url)
            assertEquals("https://myanimelist.net/people/7", cast.voiceActors.single().url)
            val profile = requireNotNull(api.entityProfile(PublicTrackingSite.MAL, TrackingEntityKind.PERSON, 7))
            assertEquals("Biography", profile.biography)
            assertEquals(cast.url, profile.people.single().url)
            assertEquals("https://myanimelist.net/anime/201", profile.works.single().item.url)
        }
    }

    @Test
    fun `Kitsu uses JSON API linkage type and treats cast and staff errors independently`() = runTest {
        val character = """{"id":"1","type":"characters","attributes":{"canonicalName":"Character","slug":"character"}}"""
        val person = """{"id":"1","type":"people","attributes":{"name":"Actor"}}"""
        val voice = """{"id":"2","type":"characterVoices","relationships":{"person":{"data":{"type":"people","id":"1"}}}}"""
        val characterEdge = """{"id":"1","type":"mediaCharacters","attributes":{"role":"main"},"relationships":{
            "character":{"data":{"type":"characters","id":"1"}},"media":{"data":{"type":"manga","id":"1"}},
            "voices":{"data":[{"type":"characterVoices","id":"2"}]}}}"""
        val manga = """{"id":"1","type":"manga","attributes":{"canonicalTitle":"Novel","subtype":"novel","slug":"novel"}}"""
        HttpClient(MockEngine { req ->
            when (req.url.encodedPath) {
                "/api/edge/anime/1/characters" -> respond("""{"data":[$characterEdge],"included":[$character,$voice,$person]}""")
                "/api/edge/anime/1/staff" -> respond("unavailable", HttpStatusCode.ServiceUnavailable)
                "/api/edge/characters/1" -> {
                    assertEquals("mediaCharacters.media,mediaCharacters.voices.person", req.url.parameters["include"])
                    val detailed = character.dropLast(1) + ""","relationships":{"mediaCharacters":{
                        "data":[{"type":"mediaCharacters","id":"1"}]}}}"""
                    respond("""{"data":$detailed,"included":[$characterEdge,$manga,$voice,$person]}""")
                }
                else -> error("Unexpected Kitsu endpoint")
            }
        }).use { client ->
            val api = PublicTrackingApi(client)
            val rails = api.entityRails(PublicTrackingSite.KITSU, 1, "VIDEO")
            assertTrue(rails.staff.isEmpty())
            assertEquals("https://kitsu.io/characters/character", rails.characters.single().url)
            assertEquals("https://kitsu.io/people/1", rails.characters.single().voiceActors.single().url)
            val profile = requireNotNull(api.entityProfile(PublicTrackingSite.KITSU, TrackingEntityKind.CHARACTER, 1))
            assertEquals("NOVEL", profile.works.single().item.mediaKind)
            assertEquals("Actor", profile.people.single().name)
        }
    }
    @Test
    fun `MangaUpdates uses 64 bit author IDs and the official read-only author series post`() = runTest {
        val authorId = 9545965743L
        HttpClient(MockEngine { req ->
            assertEquals("api.mangaupdates.com", req.url.host)
            when (req.url.encodedPath) {
                "/v1/series/17360452316" -> respond("""{"authors":[
                    {"author_id":$authorId,"name":"Writer","type":"Author","url":"https://www.mangaupdates.com/author/4dvf6b3/writer"},
                    {"author_id":$authorId,"name":"Writer","type":"Artist"}
                ]}""")
                "/v1/authors/$authorId" -> respond("""{"id":$authorId,"name":"Writer","actualname":"作者",
                    "comments":"See [a work](https://www.mangaupdates.com/series/sample/sample)"}""")
                "/v1/authors/$authorId/series" -> {
                    assertEquals("POST", req.method.value)
                    respond("""{"series_list":[{"series_id":46215829546,"title":"Work A"}]}""")
                }
                else -> error("Unexpected URL")
            }
        }).use { client ->
            val api = PublicTrackingApi(client)
            val rails = api.entityRails(PublicTrackingSite.MANGAUPDATES, 17360452316L, "MANGA")
            assertEquals(authorId.toString(), rails.staff.single().id)
            assertEquals("Author / Artist", rails.staff.single().role)
            assertNull(api.entityProfile(PublicTrackingSite.MANGAUPDATES, TrackingEntityKind.CHARACTER, authorId))
            val entity = requireNotNull(api.entityProfile(PublicTrackingSite.MANGAUPDATES, TrackingEntityKind.PERSON, authorId))
            assertEquals("See a work", entity.biography)
            assertEquals(listOf("作者"), entity.aliases)
            assertEquals(46215829546L, entity.externalWorks.single().id)
            assertTrue(entity.works.isEmpty())
            assertFalse(entity.incomplete)
        }
    }

}
