@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.skepsun.kototoro.ios

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import io.ktor.http.content.TextContent
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.tracking.discovery.TrackingSession
import org.skepsun.kototoro.tracking.discovery.TrackingMetadata
import org.skepsun.kototoro.tracking.discovery.ComicKTitleId
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.*

class IosTrackingAccountsTest {
    @Test
    fun tmdbSessionServesRecommendationsWithoutProgressAndExpiresWithoutRefresh(): Unit = runBlocking {
        val dir = NSTemporaryDirectory() + NSUUID().UUIDString
        val files = NSFileManager.defaultManager
        check(files.createDirectoryAtPath(dir, true, null, null))
        val library = IosLibrary("$dir/library.db")
        var expired = false
        val client = HttpClient(MockEngine { request ->
            assertEquals("sess", request.url.parameters["session_id"])
            if (expired) return@MockEngine respond("{}", HttpStatusCode.Unauthorized)
            val body = when (request.url.encodedPath) {
                "/3/account/5/rated/movies" -> """{"results":[{"id":2,"title":"Seed","rating":9}]}"""
                "/3/movie/2/recommendations" -> """{"results":[{"id":2,"title":"Seed"},{"id":30,"title":"新片"}]}"""
                else -> """{"results":[]}"""
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        })
        try {
            val accounts = IosTrackingAccounts(library, client)
            accounts.restore(Json.encodeToString(TrackingSession(9, "sess", userId = "5", username = "Viewer")))
            val account = accounts.accounts().single()
            assertEquals(9, account.service)
            assertFalse(account.supportsProgress)

            val page = accounts.recommendations(9, "VIDEO", 1)
            assertEquals(listOf(60L), page.items.map { it.value.remoteId })
            assertEquals("movie", page.items.single().remoteType)
            assertFalse(page.hasMore)

            expired = true
            val error = assertFailsWith<IllegalStateException> { accounts.recommendations(9, "VIDEO", 1) }
            assertFalse(error.message.orEmpty().contains("sess"))
        } finally {
            client.close()
            library.close()
            files.removeItemAtPath(dir, null)
        }
    }

    @Test
    fun personalFavouritePreviewReadsOnlyTheCurrentListAndApplyDoesNotTouchTheSite(): Unit = runBlocking {
        val dir = NSTemporaryDirectory() + NSUUID().UUIDString
        val files = NSFileManager.defaultManager
        check(files.createDirectoryAtPath(dir, true, null, null))
        val library = IosLibrary("$dir/library.db")
        val work = IosSourceContent(SourceContent(1, "Ｂｏｏｋ", emptySet(), "/book", "https://source.invalid/book",
            0f, null, "", emptySet(), null, emptySet(), SourceRef("FIXTURE", "en", "MANGA")))
        var requests = 0
        val client = HttpClient(MockEngine { request ->
            requests++
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("/v2/users/@me/mangalist", request.url.encodedPath)
            assertEquals("Bearer fixture", request.headers[HttpHeaders.Authorization])
            val data = if (request.url.parameters["status"] == "completed" && request.url.parameters["offset"] == "0") {
                """{"data":[{"node":{"id":7,"title":"Book","media_type":"manga"},
                    "list_status":{"status":"completed","score":8,"num_chapters_read":17}}]}"""
            } else """{"data":[]}"""
            respond(data, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        })
        try {
            val accounts = IosTrackingAccounts(library, client)
            library.setFavourite(work, true)
            assertFailsWith<IllegalStateException> { accounts.previewPersonalFavourites(3, listOf(work)) }
            accounts.restore(Json.encodeToString(TrackingSession(3, "fixture", userId = "5")))
            val preview = accounts.previewPersonalFavourites(3, listOf(work))
            assertEquals("7", preview.matches.single().remoteId)
            assertEquals(6, requests)
            val dao = library.database.getScrobblingDao()
            assertNull(dao.findByLocalManga(3, work.value.id))

            accounts.restore(Json.encodeToString(TrackingSession(3, "fixture", userId = "6")))
            assertFailsWith<IllegalStateException> {
                accounts.applyPersonalFavouriteLinks(preview, listOf(preview.matches.single().key))
            }
            accounts.restore(Json.encodeToString(TrackingSession(3, "fixture", userId = "5")))
            assertEquals(1, accounts.applyPersonalFavouriteLinks(preview, listOf(preview.matches.single().key)))
            val stored = assertNotNull(dao.findByLocalManga(3, work.value.id))
            assertEquals("completed", stored.status)
            assertEquals(17, stored.chapter)
            assertEquals(0.8f, stored.rating)
            assertEquals(6, requests, "Confirmation writes only the local record")
        } finally {
            client.close()
            library.close()
            files.removeItemAtPath(dir, null)
        }
    }

    @Test
    fun comickAccountKeepsOpaqueIdentityAndFractionalProgress(): Unit = runBlocking {
        val dir = NSTemporaryDirectory() + NSUUID().UUIDString
        val files = NSFileManager.defaultManager
        check(files.createDirectoryAtPath(dir, true, null, null))
        val library = IosLibrary("$dir/library.db")
        val hid = "aB7kP2xQ"
        val id = ComicKTitleId.encode(hid)
        val userId = "12345678-1234-4123-8123-123456789abc"
        var credential: String? = Json.encodeToString(TrackingSession(
            11, "fixture", userId = userId, username = "Reader",
            grantedScopes = "library:read",
        ))
        val item = """{"hid":"$hid","title":"Example Book","media_type":"manga","slug":"example-book",
            "status":1,"rating":8.5,"progress":{"unit":"chapter","hid":null,"number":"12.5","volume":"2"},
            "url":"https://comick.dev/comic/example-book"}"""
        var missing = false
        val client = HttpClient(MockEngine { request ->
            assertEquals(HttpMethod.Get, request.method, "A read-only account must never update ComicK")
            assertEquals("Bearer fixture", request.headers[HttpHeaders.Authorization])
            if (missing) return@MockEngine respond("{}", HttpStatusCode.NotFound)
            val body = when (request.url.encodedPath) {
                "/integrations/v1/me/library" -> """{"data":[$item],"next_cursor":null}"""
                "/integrations/v1/me/library/$hid" -> """{"data":$item}"""
                else -> error("Unexpected request path: ${request.url.encodedPath}")
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        })
        val work = IosSourceContent(SourceContent(1, "Example Book", emptySet(), "/book", "https://source.invalid/book",
            0f, null, "", emptySet(), null, emptySet(), SourceRef("FIXTURE", "en", "MANGA")))
        try {
            val accounts = IosTrackingAccounts(library, client)
            accounts.setComickKeychain(read = { credential }, write = { credential = it; null })
            val account = accounts.accounts().single()
            assertEquals(userId, account.userId)
            assertFalse(account.canWrite)
            assertFalse(account.supportsProgress)

            val page = accounts.collectionPage(11, "MANGA", "READING", 1)
            val catalog = page.items.single()
            assertEquals(hid, catalog.item.remoteHid)
            assertEquals(id.toString(), catalog.item.remoteId)
            assertEquals("12.5", catalog.rawProgress)
            assertEquals("2", catalog.rawVolume)
            assertFalse(page.hasMore)
            val roundTrip = assertNotNull(IosTrackingDiscovery.decodeItems(IosTrackingDiscovery.encodeItems(listOf(catalog.item))))
                .single()
            assertEquals(hid, roundTrip.remoteHid)
            assertEquals(id, roundTrip.value.remoteId)
            assertEquals(hid, roundTrip.value.toEntity().remoteHid)

            val progress = accounts.progress(work, catalog.item)
            assertTrue(progress.exists)
            assertEquals("12.5", progress.rawProgress)
            assertEquals("2", progress.rawVolume)
            assertEquals(8.5f, progress.score)
            assertFalse(accounts.syncProgress(work, 11))
            missing = true
            assertFalse(accounts.link(work, catalog.item))
            assertNull(library.database.getScrobblingDao().findByLocalManga(11, work.value.id))
            assertFailsWith<IllegalArgumentException> {
                accounts.updateComick(work, catalog.item, "COMPLETED", null, null, null)
            }
        } finally {
            client.close()
            library.close()
            files.removeItemAtPath(dir, null)
        }
    }

    @Test
    fun comickRotatingKeychainCannotReturnRetiredRefreshToken() {
        val userId = "12345678-1234-4123-8123-123456789abc"
        var credential: String? = null
        val store = IosComickKeychainStore(read = { credential }, write = { credential = it; null })
        val session = TrackingSession(11, "access", "refresh", userId, grantedScopes = "library:read offline_access")
        store.save(session)
        assertEquals(session, store.load())
        store.beginRotation(session)
        assertNull(store.load())
        // A fresh application process sees the pending record and cannot replay the old token.
        assertNull(IosComickKeychainStore(read = { credential }, write = { credential = it; null }).load())
        val replacement = session.copy(accessToken = "newAccess", refreshToken = "newRefresh")
        store.finishRotation(replacement)
        assertEquals(replacement, store.load())
        assertFailsWith<IllegalStateException> { store.beginRotation(session) }
        // The pending record still names the account, so reconnecting it is not treated as a switch.
        assertEquals(userId, store.lastAccount())
        store.beginRotation(replacement)
        assertNull(store.load())
        assertEquals(userId, store.lastAccount())
        // An exchange that never reached the server returns to the untouched pair.
        store.cancelRotation(replacement)
        assertEquals(replacement, store.load())
        store.clear()
        assertNull(credential)
        assertNull(store.lastAccount())
    }

    @Test
    fun comickRejectsWrongOrRepeatedOAuthCallbackFieldsBeforeNetwork(): Unit = runBlocking {
        val dir = NSTemporaryDirectory() + NSUUID().UUIDString
        val files = NSFileManager.defaultManager
        check(files.createDirectoryAtPath(dir, true, null, null))
        val library = IosLibrary("$dir/library.db")
        val client = HttpClient(MockEngine { error("Invalid callback must never reach the token endpoint") })
        val state = "a".repeat(43)
        val verifier = "b".repeat(43)
        var credential: String? = null
        val redirect = "org.skepsun.kototoro:/oauth/comick"
        try {
            val accounts = IosTrackingAccounts(library, client)
            accounts.setComickKeychain(read = { credential }, write = { credential = it; null })
            val address = Url(accounts.authorizationUrl(11, state, verifier))
            assertEquals(redirect, address.parameters["redirect_uri"])
            assertEquals("S256", address.parameters["code_challenge_method"])
            assertEquals("MgYnVkEdzXyKlMgnQplInujilDuQeVVI", address.parameters["client_id"])
            assertNotEquals(verifier, address.parameters["code_challenge"])
            for (bad in listOf(
                "org.skepsun.kototoro://oauth/comick?code=x&state=$state",
                "$redirect?code=x&state=wrong",
                "$redirect?code=x&state=$state&state=$state",
                "$redirect?code=x&code=y&state=$state",
                "$redirect?error=access_denied&state=$state",
            )) {
                assertFailsWith<IllegalArgumentException> { accounts.authorizeComick(bad, state, verifier) }
            }
            assertNull(credential)
            assertTrue(accounts.accounts().isEmpty())
        } finally {
            client.close()
            library.close()
            files.removeItemAtPath(dir, null)
        }
    }

    @Test
    fun comickManualStatusProgressAndRatingWritesPreserveUnchangedValues(): Unit = runBlocking {
        val dir = NSTemporaryDirectory() + NSUUID().UUIDString
        val files = NSFileManager.defaultManager
        check(files.createDirectoryAtPath(dir, true, null, null))
        val library = IosLibrary("$dir/library.db")
        val hid = "aB7kP2xQ"
        val id = ComicKTitleId.encode(hid)
        var credential: String? = Json.encodeToString(TrackingSession(
            11, "fixture", "refresh", "12345678-1234-4123-8123-123456789abc", "Reader",
            grantedScopes = "library:read library:write offline_access",
        ))
        val item = IosTrackingItem(TrackingMetadata(
            11, id, "Example Book", url = "https://comick.dev/comic/example-book", mediaKind = "MANGA", rawHid = hid,
        ), detailed = true)
        val work = IosSourceContent(SourceContent(1, "Example Book", emptySet(), "/book", "https://source.invalid/book",
            0f, null, "", emptySet(), null, emptySet(), SourceRef("FIXTURE", "en", "MANGA")))
        var status = 1
        var chapter = "12.5"
        var rating = "8.5"
        var writeCount = 0
        var revokeCount = 0
        val expected = listOf(
            """{"status":2}""",
            """{"progress":{"number":"12.75","volume":"2"}}""",
            """{"rating":null}""",
        ).map { Json.parseToJsonElement(it).jsonObject }
        val client = HttpClient(MockEngine { request ->
            if (request.url.encodedPath.endsWith("/revoke")) {
                revokeCount++
                return@MockEngine respond("{}", HttpStatusCode.ServiceUnavailable)
            }
            assertEquals("/integrations/v1/me/library/$hid", request.url.encodedPath)
            assertEquals("Bearer fixture", request.headers[HttpHeaders.Authorization])
            if (request.method == HttpMethod.Patch) {
                assertEquals(expected[writeCount], Json.parseToJsonElement((request.body as TextContent).text).jsonObject)
                when (writeCount++) {
                    0 -> status = 2
                    1 -> chapter = "12.75"
                    2 -> rating = "null"
                }
            } else assertEquals(HttpMethod.Get, request.method)
            val body = """{"data":{"hid":"$hid","title":"Example Book","media_type":"manga","status":$status,
                "rating":$rating,"progress":{"unit":"chapter","number":"$chapter","volume":"2"}}}"""
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        })
        try {
            val accounts = IosTrackingAccounts(library, client)
            accounts.setComickKeychain(read = { credential }, write = { credential = it; null })
            assertTrue(accounts.accounts().single().canWrite)
            val dao = library.database.getScrobblingDao()

            val completed = accounts.updateComick(work, item, "COMPLETED", null, null, null)
            assertEquals("12.5", completed.rawProgress)
            assertEquals(8.5f, completed.score)
            val stored = assertNotNull(dao.findByLocalManga(11, work.value.id))
            assertEquals(hid, stored.remoteHid)
            assertEquals(id, stored.targetId)
            assertEquals("12.5", stored.rawProgress)
            assertEquals("2", stored.rawVolume)
            assertEquals(0, stored.chapter)

            val advanced = accounts.updateComick(work, item, null, "12.75", "2", null)
            assertEquals("12.75", advanced.rawProgress)
            assertEquals("COMPLETED", advanced.status)
            assertEquals(8.5f, advanced.score)

            assertTrue(accounts.rate(work, 11, 0f))
            val cleared = assertNotNull(dao.findByLocalManga(11, work.value.id))
            assertEquals("12.75", cleared.rawProgress)
            assertEquals("2", cleared.rawVolume)
            assertEquals(0f, cleared.rating)
            assertEquals(3, writeCount)

            // Local account is removed even if the server cannot confirm token revocation.
            assertFailsWith<IllegalStateException> { accounts.disconnect(11) }
            assertTrue(revokeCount > 0)
            assertNull(credential)
            assertTrue(accounts.accounts().isEmpty())
            assertNull(dao.findByLocalManga(11, work.value.id))
        } finally {
            client.close()
            library.close()
            files.removeItemAtPath(dir, null)
        }
    }

}
