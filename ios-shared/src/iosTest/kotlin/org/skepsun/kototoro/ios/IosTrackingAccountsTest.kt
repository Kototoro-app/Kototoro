@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.skepsun.kototoro.ios

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.tracking.discovery.TrackingSession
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

}
