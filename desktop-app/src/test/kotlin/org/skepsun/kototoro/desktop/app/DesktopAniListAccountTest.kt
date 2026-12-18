package org.skepsun.kototoro.desktop.app

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.core.library.AniListSyncResult
import org.skepsun.kototoro.desktop.runtime.DesktopRuntime
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

internal class DesktopAniListAccountTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun compareHonorsOptInAndOptOutBeforeReadingProgress() = runBlocking {
        DesktopRuntime.open(directory).use { runtime ->
            val settings = DesktopTrackerProgressSettings(runtime.preferences.open("desktop_tracking"))
            val client = HttpClient(MockEngine { error("Not linked; should not request remote progress") })
            DesktopAniListAccount(MemoryCredentials(), client, progressAllowed = { settings.enabled.value }).use { account ->
                suspend fun compare() = account.compareProgress(runtime.database, 42, null, false).result
                assertSame(AniListSyncResult.Stale, compare())
                settings.setEnabled(true)
                assertTrue(compare() is AniListSyncResult.Held)
                settings.setEnabled(false)
                assertSame(AniListSyncResult.Stale, compare())
            }
        }
    }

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

    @Test
    fun malBearerTokenUsesOnlyMalAndRejectsCrossSiteRestore() = runBlocking {
        val store = MemoryCredentials()
        val client = HttpClient(MockEngine { req ->
            assertEquals("api.myanimelist.net", req.url.host)
            assertEquals("/v2/users/@me", req.url.encodedPath)
            assertEquals("Bearer mal-test-token", req.headers[HttpHeaders.Authorization])
            respond("""{"id":12,"name":"MAL Reader"}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        DesktopAniListAccount(store, client, org.skepsun.kototoro.tracking.discovery.PublicTrackingSite.MAL).use {
            it.connect("mal-test-token")
            assertEquals("MAL Reader", it.ui.value.name)
            assertFalse(it.ui.value.toString().contains("mal-test-token"))
        }
        val offlineClient = HttpClient(MockEngine { error("restore must not contact remote") })
        DesktopAniListAccount(store, offlineClient).use {
            it.restore()
            assertNull(it.ui.value.name)
            assertEquals(DesktopAniListAccount.Failure.CREDENTIAL_STORE, it.ui.value.failure)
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
