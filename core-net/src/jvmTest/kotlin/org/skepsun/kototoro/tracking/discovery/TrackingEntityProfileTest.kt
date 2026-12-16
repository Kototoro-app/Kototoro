package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TrackingEntityProfileTest {
    @Test
    fun `AniList character dedupes matching voices and works without conflating identity kinds`() = runTest {
        HttpClient(MockEngine { request ->
            assertTrue((request.body as TextContent).text.contains("Character(id: 41)"))
            val credit = """{"characterRole":"MAIN","node":{"id":41,"type":"ANIME","title":{"romaji":"Work"}},
                "voiceActors":[{"id":41,"name":{"full":"Actor"}},null,{"id":null,"name":{"full":"No ID"}}]}"""
            respond("""{"data":{"Character":{"id":41,"name":{"full":"Character","native":"別名","alternative":["別名"]},
                "description":"Biography","media":{"edges":[$credit,$credit]}}}}""")
        }).use { client ->
            val profile = assertNotNullValue(PublicTrackingApi(client)
                .entityProfile(PublicTrackingSite.ANILIST, TrackingEntityKind.CHARACTER, 41))
            assertEquals("https://anilist.co/character/41", profile.identity.url)
            assertEquals(listOf("別名"), profile.aliases)
            assertEquals("Biography", profile.biography)
            assertEquals("https://anilist.co/staff/41", profile.people.single().url)
            assertEquals("VIDEO", profile.works.single().item.mediaKind)
            assertFalse(profile.incomplete)
        }
    }

    @Test
    fun `Bangumi person displays the profile even when one related request fails`() = runTest {
        HttpClient(MockEngine { request ->
            when (request.url.encodedPath) {
                "/v0/persons/33" -> respond("""{"id":33,"name":"Actor","images":null,
                    "infobox":[{"key":"别名","value":[{"v":"Alias"},null]}]}""")
                "/v0/persons/33/subjects" -> respond("unavailable", HttpStatusCode.ServiceUnavailable)
                "/v0/persons/33/characters" -> respond("""[
                    {"id":33,"name":"Character","staff":"配音","subject_id":72},
                    {"id":33,"name":"Character","staff":"配音","subject_id":93}
                ]""")
                else -> error("Unexpected URL: ${request.url}")
            }
        }).use { client ->
            val profile = assertNotNullValue(PublicTrackingApi(client)
                .entityProfile(PublicTrackingSite.BANGUMI, TrackingEntityKind.PERSON, 33))
            assertEquals("https://bgm.tv/person/33", profile.identity.url)
            assertEquals("https://bgm.tv/character/33", profile.people.single().url)
            assertEquals(listOf("Alias"), profile.aliases)
            assertNull(profile.identity.image)
            assertTrue(profile.works.isEmpty())
            assertTrue(profile.incomplete)
        }
    }

    @Test
    fun `Bangumi work credit uses native route for animation and original site for ambiguous books`() = runTest {
        HttpClient(MockEngine { request ->
            when (request.url.encodedPath) {
                "/v0/characters/14" -> respond("""{"id":14,"name":"Character","summary":"Story"}""")
                "/v0/characters/14/persons" -> respond("[]")
                "/v0/characters/14/subjects" -> respond("""[
                    {"id":10,"type":2,"name":"Animation","name_cn":"动画","image":"https://example.com/c.jpg"},
                    {"id":11,"type":1,"name":"Book","name_cn":"","staff":"主角"},
                    {"id":11,"type":1,"name":"Duplicate","name_cn":""},
                    {"id":0,"type":2,"name":"No identity"}
                ]""")
                else -> error("Unexpected URL: ${request.url}")
            }
        }).use { client ->
            val profile = assertNotNullValue(PublicTrackingApi(client)
                .entityProfile(PublicTrackingSite.BANGUMI, TrackingEntityKind.CHARACTER, 14))
            assertEquals("动画", profile.works.single().item.title)
            assertEquals("VIDEO", profile.works.single().item.mediaKind)
            assertEquals("https://example.com/c.jpg", profile.works.single().item.coverUrl)
            assertEquals("Book", profile.externalWorks.single().title)
            assertEquals("https://bgm.tv/subject/11", profile.externalWorks.single().url)
            assertFalse(profile.incomplete)
        }
    }

    @Test
    fun `unsupported provider requires no request`() = runTest {
        HttpClient(MockEngine { error("No request expected") }).use { client ->
            assertNull(PublicTrackingApi(client)
                .entityProfile(PublicTrackingSite.SHIKIMORI, TrackingEntityKind.PERSON, 42))
        }
    }

    private fun <T : Any> assertNotNullValue(value: T?): T {
        assertNotNull(value)
        return requireNotNull(value)
    }
}
