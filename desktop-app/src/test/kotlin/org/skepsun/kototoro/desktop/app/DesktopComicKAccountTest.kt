package org.skepsun.kototoro.desktop.app

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.skepsun.kototoro.tracking.discovery.ComicKTitleId
import io.ktor.http.Url
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.tracking.discovery.PublicTrackingSite
import org.skepsun.kototoro.tracking.discovery.TrackingSession
import java.net.HttpURLConnection
import java.net.URI

internal class DesktopComicKAccountTest {
    @Test
    fun exactLoopbackCallbackRejectsWrongPathStateAndDuplicates() = runBlocking {
        val state = "test-state"
        val result = ComicKLoopback.receive(state) {
            fun request(uri: String): Int {
                val connection = URI(uri).toURL().openConnection() as HttpURLConnection
                connection.connectTimeout = 2000
                connection.readTimeout = 2000
                try {
                    return connection.responseCode.also { if (it >= 400) connection.errorStream?.close() else connection.inputStream.close() }
                } finally {
                    connection.disconnect()
                }
            }
            assertEquals(400, request("http://127.0.0.1:30337/wrong?state=$state&code=bad"))
            assertEquals(400, request("$DESKTOP_COMICK_REDIRECT?state=wrong&code=bad"))
            assertEquals(400, request("$DESKTOP_COMICK_REDIRECT?state=$state&code=bad&code=duplicate"))
            assertEquals(200, request("$DESKTOP_COMICK_REDIRECT?state=$state&code=correct"))
        }
        assertEquals("$DESKTOP_COMICK_REDIRECT?state=$state&code=correct", result)
    }

    @Test
    fun nativeFallbackUsesExactCallbackAndNeverAllowsInventedState() = runBlocking {
        val store = MemoryCredentials()
        var url: String? = null
        var requests = 0
        val http = HttpClient(MockEngine { requests++; respond("{}", HttpStatusCode.Unauthorized) })
        DesktopComicKAccount(store, http, openBrowser = { url = it; true }).use { account ->
            account.beginNative()
            val auth = Url(requireNotNull(url))
            assertEquals("S256", auth.parameters["code_challenge_method"])
            assertEquals(NATIVE_COMICK_REDIRECT, auth.parameters["redirect_uri"])
            assertTrue(auth.parameters["state"]!!.length >= 43)
            assertTrue(auth.parameters["code_challenge"]!!.length >= 43)
            account.completeNative("$NATIVE_COMICK_REDIRECT?state=wrong&code=fake")
            assertNull(account.ui.value.name)
            assertNull(store.value)
            assertEquals(0, requests)
            // Even the correct state is no longer valid after the failed callback.
            account.completeNative("$NATIVE_COMICK_REDIRECT?state=${auth.parameters["state"]}&code=fake")
            assertEquals(0, requests)
        }
    }

    @Test
    fun restoresOpaqueAccountIdentityOnlyAndDoesNotExposeSecret() = runBlocking {
        val store = MemoryCredentials().apply {
            value = Json.encodeToString(TrackingSession.serializer(), TrackingSession(
                service = PublicTrackingSite.COMICK.id, accessToken = "secret-test-token",
                refreshToken = "secret-refresh-token", userId = "12345678-1234-4123-8123-123456789abc", username = "Reader", grantedScopes = "library:read",
            ))
        }
        val http = HttpClient(MockEngine { error("Restore is local-only") })
        DesktopComicKAccount(store, http).use { account ->
            account.restore()
            assertEquals("Reader", account.ui.value.name)
            assertFalse(account.ui.value.toString().contains("secret-test-token"))
        }
    }

    @Test
    fun disruptedRefreshMarkerRequiresReconnect() = runBlocking {
        val store = MemoryCredentials().apply { value = "comick-refresh-pending-v1" }
        DesktopComicKAccount(store, HttpClient(MockEngine { error("Do not reuse interrupted refresh") })).use { account ->
            account.restore()
            assertNull(account.ui.value.name)
            assertEquals(DesktopComicKAccount.Failure.CONNECTION, account.ui.value.failure)
        }
    }

    @Test
    fun aReadOnlyGrantCannotEditEvenWithExplicitRequest() = runBlocking {
        val store = connectedStore("library:read")
        var requests = 0
        val http = HttpClient(MockEngine { request ->
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("/integrations/v1/me/library/0FiLFYD1", request.url.encodedPath)
            requests++
            respond(fixture("12.5"))
        })
        DesktopComicKAccount(store, http).use { account ->
            account.restore()
            assertFalse(account.ui.value.canWrite)
            val read = account.observe(ComicKTitleId.encode("0FiLFYD1"), "MANGA")
            assertEquals("12.5", read.entry?.rawProgress)
            assertTrue(runCatching { account.edit(read, DesktopComicKAccount.Edit(progress = "13.5")) }.isFailure)
            assertEquals(1, requests)
        }
    }

    @Test
    fun explicitFractionalEditPreservesRawVolumeAndNeverWritesUnselectedRating() = runBlocking {
        val store = connectedStore("library:read library:write")
        var writes = 0
        val http = HttpClient(MockEngine { request ->
            assertEquals("api.comick.dev", request.url.host)
            assertEquals("/integrations/v1/me/library/0FiLFYD1", request.url.encodedPath)
            when (request.method) {
                HttpMethod.Get -> respond(fixture(if (writes == 0) "11.5" else "12.5"))
                HttpMethod.Patch -> {
                    writes++
                    val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                    assertEquals(setOf("progress"), body.keys)
                    val raw = body.getValue("progress").jsonObject
                    assertEquals("12.5", raw.getValue("number").jsonPrimitive.content)
                    assertEquals("2.5", raw.getValue("volume").jsonPrimitive.content)
                    respond(fixture("12.5"))
                }
                else -> error("unexpected method")
            }
        })
        DesktopComicKAccount(store, http).use { account ->
            account.restore()
            assertTrue(account.ui.value.canWrite)
            val read = account.observe(ComicKTitleId.encode("0FiLFYD1"), "MANGA")
            assertEquals("11.5", read.entry?.rawProgress)
            val updated = account.edit(read, DesktopComicKAccount.Edit(progress = "12.5"))
            assertEquals("12.5", updated.entry?.rawProgress)
            assertEquals("2.5", updated.entry?.rawVolume)
            assertEquals(1, writes)
        }
    }

    @Test
    fun changeInRemoteProgressBetweenReadAndEditDoesNotWrite() = runBlocking {
        var reads = 0
        val http = HttpClient(MockEngine { request ->
            assertEquals(HttpMethod.Get, request.method)
            reads++
            respond(fixture(if (reads == 1) "11.5" else "13.5"))
        })
        DesktopComicKAccount(connectedStore("library:read library:write"), http).use { account ->
            account.restore()
            val read = account.observe(ComicKTitleId.encode("0FiLFYD1"), "MANGA")
            assertTrue(runCatching { account.edit(read, DesktopComicKAccount.Edit(progress = "12.5")) }.isFailure)
            assertEquals(2, reads)
        }
    }

    @Test
    fun refreshThatNeverConnectedKeepsTheAccountButAnAmbiguousFailureDoesNot() = runBlocking {
        for ((failure, kept) in listOf(
            java.net.ConnectException("offline") to true,
            java.net.UnknownHostException("comick.dev") to true,
            java.net.SocketTimeoutException("read") to false,
        )) {
            val store = connectedStore("library:read", refresh = "refresh")
            val before = store.value
            val http = HttpClient(MockEngine { request ->
                if (request.url.encodedPath.endsWith("/token")) throw failure
                respond("{}", HttpStatusCode.Unauthorized)
            })
            DesktopComicKAccount(store, http).use { account ->
                account.restore()
                assertTrue(runCatching { account.observe(ComicKTitleId.encode("0FiLFYD1"), "MANGA") }.isFailure)
                assertEquals(if (kept) "Reader" else null, account.ui.value.name, failure.toString())
                assertEquals(if (kept) before else "comick-refresh-pending-v1", store.value, failure.toString())
            }
        }
    }

    @Test
    fun leavingThePageDuringRotationStillStoresTheReplacement() = runBlocking {
        val store = connectedStore("library:read", refresh = "refresh")
        val started = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        val http = HttpClient(MockEngine { request ->
            if (request.url.encodedPath.endsWith("/token")) {
                started.complete(Unit)
                proceed.await()
                respond("""{"access_token":"new-token","token_type":"Bearer","scope":"library:read","refresh_token":"next"}""")
            } else respond("{}", HttpStatusCode.Unauthorized)
        })
        DesktopComicKAccount(store, http).use { account ->
            account.restore()
            val job = launch { account.observe(ComicKTitleId.encode("0FiLFYD1"), "MANGA") }
            started.await()
            job.cancel()
            proceed.complete(Unit)
            job.join()
            val saved = Json.decodeFromString(TrackingSession.serializer(), requireNotNull(store.value))
            assertEquals("new-token", saved.accessToken)
            assertEquals("next", saved.refreshToken)
            assertEquals("Reader", account.ui.value.name)
        }
    }

    private fun connectedStore(scope: String, refresh: String? = null) = MemoryCredentials().apply {
        value = Json.encodeToString(TrackingSession.serializer(), TrackingSession(
            service = PublicTrackingSite.COMICK.id, accessToken = "test-token", refreshToken = refresh, userId = "12345678-1234-4123-8123-123456789abc",
            username = "Reader", grantedScopes = scope,
        ))
    }

    private fun fixture(progress: String) = """{"data":{"hid":"0FiLFYD1","title":"Frieren","slug":"frieren",
        "media_type":"manga","status":1,"status_name":"reading","rating":8.5,"url":"https://comick.dev/comic/frieren",
        "progress":{"unit":"chapter","hid":null,"number":"$progress","volume":"2.5"}}}"""

    private class MemoryCredentials : DesktopDriveCredentialStore {
        var value: String? = null
        override fun read() = value
        override fun write(value: String) { this.value = value }
        override fun clear() { value = null }
    }
}
