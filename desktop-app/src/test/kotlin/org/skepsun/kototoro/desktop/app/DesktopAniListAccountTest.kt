package org.skepsun.kototoro.desktop.app

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

internal class DesktopAniListAccountTest {
    @Test
    fun verifiesThenRestoresAndDisconnectsOnlyTheLocalCredential() = runBlocking {
        val store = MemoryCredentials()
        var requests = 0
        fun client() = HttpClient(MockEngine { req ->
            requests++
            assertEquals("graphql.anilist.co", req.url.host)
            assertEquals("Bearer valid-test-token", req.headers[HttpHeaders.Authorization])
            respond("""{"data":{"Viewer":{"id":12,"name":"Reader"}}}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        DesktopAniListAccount(store, client()).use {
            it.connect("valid-test-token")
            assertEquals("Reader", it.ui.value.name)
            assertFalse(it.ui.value.toString().contains("valid-test-token"))
        }
        assertNotNull(store.value)
        DesktopAniListAccount(store, client()).use {
            it.restore()
            assertEquals("Reader", it.ui.value.name)
            it.disconnect()
            assertNull(it.ui.value.name)
        }
        assertEquals(1, requests)
        assertNull(store.value)
    }

    @Test
    fun doesNotStoreRejectedToken() = runBlocking {
        val store = MemoryCredentials()
        val http = HttpClient(MockEngine { respond("{}", HttpStatusCode.Unauthorized) })
        DesktopAniListAccount(store, http).use {
            it.connect("rejected-test-token")
            assertEquals(DesktopAniListAccount.Failure.CONNECTION, it.ui.value.failure)
            assertNull(it.ui.value.name)
            assertNull(store.value)
        }
    }

    @Test
    fun credentialWriteFailureDoesNotExposeAConnectedAccount() = runBlocking {
        val store = MemoryCredentials(rejectWrites = true)
        val http = HttpClient(MockEngine {
            respond("""{"data":{"Viewer":{"id":12,"name":"Reader"}}}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        DesktopAniListAccount(store, http).use {
            it.connect("test-token")
            assertEquals(DesktopAniListAccount.Failure.CREDENTIAL_STORE, it.ui.value.failure)
            assertNull(it.ui.value.name)
            assertNull(store.value)
        }
    }

    private class MemoryCredentials(private val rejectWrites: Boolean = false) : DesktopDriveCredentialStore {
        var value: String? = null
        override fun read() = value
        override fun write(value: String) {
            if (rejectWrites) error("Storage unavailable")
            this.value = value
        }
        override fun clear() { value = null }
    }
}
