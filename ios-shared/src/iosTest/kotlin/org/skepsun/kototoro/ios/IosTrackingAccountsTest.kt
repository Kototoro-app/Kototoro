@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.skepsun.kototoro.ios

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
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
}
