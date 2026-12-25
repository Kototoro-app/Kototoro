package org.skepsun.kototoro.desktop.app

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.java.Java
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.ResponseException
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.skepsun.kototoro.tracking.discovery.PublicTrackingApi
import org.skepsun.kototoro.tracking.discovery.PublicTrackingSite
import org.skepsun.kototoro.tracking.discovery.TrackingAccountApi
import org.skepsun.kototoro.tracking.discovery.TrackingEntry
import org.skepsun.kototoro.tracking.discovery.TrackingPage
import org.skepsun.kototoro.tracking.discovery.TrackingSession
import org.skepsun.kototoro.tracking.discovery.isComicKRefreshUnsent
import java.io.Closeable
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.URI
import java.net.UnknownHostException
import java.nio.channels.UnresolvedAddressException
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException

internal const val DESKTOP_COMICK_REDIRECT = "http://127.0.0.1:30337/oauth/comick"
internal const val NATIVE_COMICK_REDIRECT = "org.skepsun.kototoro:/oauth/comick"

/**
 * A ComicK public native client, separate from the integer-progress trackers.
 * No background account reads or writes, and no credentials in preferences or Room.
 */
internal class DesktopComicKAccount(
    private val credentials: DesktopDriveCredentialStore,
    private val http: HttpClient = HttpClient(Java) {
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            requestTimeoutMillis = 25_000
        }
    },
    private val openBrowser: (String) -> Boolean = ::openDesktopUrl,
) : Closeable {
    enum class Failure { CREDENTIAL_STORE, CONNECTION, CALLBACK, BROWSER, REVOKE }
    data class Ui(
        val name: String? = null,
        val busy: Boolean = false,
        val failure: Failure? = null,
        val canWrite: Boolean = false,
        val epoch: Long = 0,
    )

    data class Observation internal constructor(
        val remoteId: Long,
        val kind: String,
        val entry: TrackingEntry?,
        internal val epoch: Long,
    )

    /** Null fields mean OMIT, never reset an unknown or nonnumeric progress value to zero. */
    data class Edit(val status: String? = null, val score: Float? = null, val progress: String? = null, val volume: String? = null) {
        init {
            require(status != null || score != null || progress != null)
            require(volume == null || progress != null)
            require(score == null || (score in 0f..10f && score % 1f == 0f))
        }
    }

    private val site = PublicTrackingSite.COMICK
    private val nativeApi = TrackingAccountApi(http, emptyMap(), comickRedirect = NATIVE_COMICK_REDIRECT)
    private val loopbackApi = TrackingAccountApi(http, emptyMap(), comickRedirect = DESKTOP_COMICK_REDIRECT)
    private val catalog = PublicTrackingApi(http)
    private val gate = Mutex()
    private val mutableUi = MutableStateFlow(Ui())
    val ui = mutableUi.asStateFlow()
    private var restored = false
    private var epoch = 0L
    private var session: TrackingSession? = null
    private var pendingNative: Attempt? = null

    // These values deliberately have no data-class toString, and are never persisted.
    private class Attempt(
        val state: String = randomToken(),
        val verifier: String = randomToken(),
        val started: Long = System.nanoTime(),
    ) {
        fun isCurrent() = System.nanoTime() - started in 0..TimeUnit.MINUTES.toNanos(5)
    }

    suspend fun restore() = guarded {
        if (restored) return@guarded
        try {
            // A refresh interrupted after the rotating token was consumed must reconnect rather than reuse it.
            val saved = credentials.read()
            session = if (saved == REFRESH_PENDING) null else saved?.let { Json.decodeFromString<TrackingSession>(it).validated() }
            restored = true
            epoch++
            mutableUi.value = Ui(name = session?.username, failure = Failure.CONNECTION.takeIf { saved == REFRESH_PENDING },
                canWrite = session?.canWriteComick == true, epoch = epoch)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            mutableUi.value = Ui(failure = Failure.CREDENTIAL_STORE)
        }
    }

    suspend fun connectLoopback() = connectWith {
        pendingNative = null
        val attempt = Attempt()
        val callback = ComicKLoopback.receive(attempt.state) {
            if (!openBrowser(loopbackApi.authorizationUrl(site.id, attempt.state, attempt.verifier))) {
                throw OAuthFailure(Failure.BROWSER)
            }
        }
        loopbackApi.authorizeComickCallback(callback, attempt.state, attempt.verifier)
    }

    /** Fallback only: when a browser exposes the full native redirect, the user may paste it here. */
    suspend fun beginNative() = guarded {
        pendingNative = null
        mutableUi.value = mutableUi.value.copy(failure = null)
        val attempt = Attempt()
        try {
            if (!openBrowser(nativeApi.authorizationUrl(site.id, attempt.state, attempt.verifier))) {
                throw OAuthFailure(Failure.BROWSER)
            }
            pendingNative = attempt
        } catch (error: CancellationException) {
            throw error
        } catch (error: OAuthFailure) {
            mutableUi.value = mutableUi.value.copy(failure = error.failure)
        } catch (_: Exception) {
            mutableUi.value = mutableUi.value.copy(failure = Failure.CONNECTION)
        }
    }

    suspend fun completeNative(callback: String) = connectWith {
        val attempt = pendingNative
        pendingNative = null // single-use even on a malformed or denied callback
        if (attempt == null || !attempt.isCurrent() || callback.length > 8192 ||
            !callback.startsWith("$NATIVE_COMICK_REDIRECT?")) throw OAuthFailure(Failure.CALLBACK)
        nativeApi.authorizeComickCallback(callback, attempt.state, attempt.verifier)
    }

    suspend fun cancelNative() = guarded { pendingNative = null }

    private suspend fun connectWith(authorize: suspend () -> TrackingSession) = guarded {
        mutableUi.value = mutableUi.value.copy(busy = true, failure = null)
        try {
            val verified = try {
                authorize().validated()
            } catch (error: CancellationException) {
                throw error
            } catch (error: OAuthFailure) {
                mutableUi.value = mutableUi.value.copy(failure = error.failure)
                return@guarded
            } catch (_: Exception) {
                mutableUi.value = mutableUi.value.copy(failure = Failure.CONNECTION)
                return@guarded
            }
            try {
                credentials.write(Json.encodeToString(TrackingSession.serializer(), verified))
                session = verified
                restored = true
                epoch++
                mutableUi.value = Ui(name = verified.username, canWrite = verified.canWriteComick, epoch = epoch)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                mutableUi.value = mutableUi.value.copy(failure = Failure.CREDENTIAL_STORE)
            }
        } finally {
            mutableUi.value = mutableUi.value.copy(busy = false)
        }
    }

    suspend fun disconnect() = guarded {
        mutableUi.value = mutableUi.value.copy(busy = true, failure = null)
        pendingNative = null
        val previous = session
        try {
            // Clear before revoking: cancellation/timeout after a successful remote revocation must never
            // resurrect that credential from disk. The previous token stays only in this call's memory.
            try {
                credentials.clear()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                mutableUi.value = mutableUi.value.copy(failure = Failure.CREDENTIAL_STORE)
                return@guarded
            }
            session = null
            restored = true
            epoch++
            mutableUi.value = Ui(busy = true, epoch = epoch)
            if (previous != null) {
                try {
                    nativeApi.revokeComick(previous)
                } catch (error: CancellationException) {
                    mutableUi.value = Ui(failure = Failure.REVOKE, epoch = epoch)
                    throw error
                } catch (_: Exception) {
                    mutableUi.value = Ui(failure = Failure.REVOKE, epoch = epoch)
                }
            }
        } finally {
            mutableUi.value = mutableUi.value.copy(busy = false)
        }
    }

    suspend fun search(query: String, kind: String, page: Int = 1): TrackingPage = withContext(Dispatchers.IO) {
        catalog.searchPage(site, query, kind, page)
    }

    /** The raw opaque HID is represented reversibly in the shared catalog ID, never hashed by the desktop. */
    suspend fun observe(remoteId: Long, kind: String): Observation = withContext(Dispatchers.IO) {
        gate.withLock { Observation(remoteId, kind, readWithRefresh(remoteId, kind), epoch) }
    }

    /**
     * Explicit user edit only. Recheck the same account and the currently observed remote entry first; never
     * replay a write after an uncertain network failure. The provider has no compare-and-swap endpoint, so this
     * can detect changes before the request but cannot eliminate a simultaneous external writer.
     */
    suspend fun edit(observed: Observation, edit: Edit): Observation = withContext(Dispatchers.IO) {
        gate.withLock {
            require(observed.epoch == epoch && session?.canWriteComick == true)
            val latest = readWithRefresh(observed.remoteId, observed.kind)
            check(latest == observed.entry && observed.epoch == epoch && session?.canWriteComick == true) {
                "ComicK entry changed; refresh before editing"
            }
            val account = requireNotNull(session)
            require(latest != null || edit.status != null)
            val written = nativeApi.editComick(account, observed.remoteId, status = edit.status,
                score = edit.score, progress = edit.progress,
                // A number-only write replaces the progress object. Preserve an existing raw volume if
                // the user didn't provide a different one, including nonnumeric volume labels.
                volume = if (edit.progress != null) edit.volume ?: latest?.rawVolume else null,
                existing = latest != null, expectedEntry = latest, checkExpected = true)
            checkNotNull(written) { "ComicK entry no longer exists" }
            Observation(observed.remoteId, observed.kind, written, epoch)
        }
    }

    private suspend fun readWithRefresh(remoteId: Long, kind: String): TrackingEntry? {
        val account = session ?: error("ComicK not connected")
        return try {
            nativeApi.entry(account, remoteId, kind)
        } catch (error: ResponseException) {
            if (error.response.status != HttpStatusCode.Unauthorized || account.refreshToken.isNullOrBlank()) throw error
            // Leaving the page must not interrupt an exchange that may already have retired the token.
            withContext(NonCancellable) { rotate(account) }
            nativeApi.entry(requireNotNull(session), remoteId, kind)
        }
    }

    /**
     * Rotating refresh tokens: write a durable reconnect marker BEFORE requesting rotation. If rotation or the
     * replacement write fails, never reuse the prior refresh token unless the request was never processed.
     */
    private suspend fun rotate(account: TrackingSession) {
        credentials.write(REFRESH_PENDING)
        session = null
        try {
            val renewed = nativeApi.refresh(account).validated()
            require(renewed.userId == account.userId)
            credentials.write(Json.encodeToString(TrackingSession.serializer(), renewed))
            session = renewed
            mutableUi.value = Ui(name = renewed.username, canWrite = renewed.canWriteComick, epoch = epoch)
        } catch (failure: Exception) {
            val kept = isComicKRefreshUnsent(failure, ::isConnectFailure) && runCatching {
                credentials.write(Json.encodeToString(TrackingSession.serializer(), account))
            }.isSuccess
            if (kept) {
                session = account
            } else {
                epoch++
                mutableUi.value = Ui(failure = Failure.CONNECTION, epoch = epoch)
            }
            throw failure
        }
    }

    private fun isConnectFailure(error: Throwable) = error is ConnectException || error is UnknownHostException ||
        error is NoRouteToHostException || error is UnresolvedAddressException || error is SSLHandshakeException

    private fun TrackingSession.validated(): TrackingSession = also {
        require(service == site.id && username.isNotBlank() && accessToken.isNotBlank() &&
            "library:read" in grantedScopes.orEmpty().split(' ') &&
            runCatching { java.util.UUID.fromString(userId).toString().equals(userId, ignoreCase = true) }.getOrDefault(false))
    }

    private suspend fun guarded(action: suspend () -> Unit) =
        withContext(Dispatchers.IO) { gate.withLock { action() } }

    override fun close() {
        pendingNative = null
        http.close()
    }

    companion object {
        private const val REFRESH_PENDING = "comick-refresh-pending-v1"
        private fun randomToken() = Base64.getUrlEncoder().withoutPadding().encodeToString(
            ByteArray(32).also { SecureRandom().nextBytes(it) },
        )
    }
}

private class OAuthFailure(val failure: DesktopComicKAccount.Failure) : Exception(failure.name)

/** Fixed registered loopback only. Rejects all unrelated paths, Host headers, states and duplicate parameters. */
internal object ComicKLoopback {
    private val redirect = URI(DESKTOP_COMICK_REDIRECT)

    suspend fun receive(state: String, launch: suspend () -> Unit): String {
        val server = try {
            HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), redirect.port), 0)
        } catch (_: Exception) {
            throw OAuthFailure(DesktopComicKAccount.Failure.CALLBACK)
        }
        val result = CompletableDeferred<String>()
        server.createContext("/") { exchange -> receive(exchange, state, result) }
        try {
            server.start()
            launch()
            return try {
                withTimeout(180_000) { result.await() }
            } catch (_: TimeoutCancellationException) {
                throw OAuthFailure(DesktopComicKAccount.Failure.CALLBACK)
            }
        } finally {
            server.stop(0)
            result.cancel()
        }
    }

    private fun receive(exchange: HttpExchange, state: String, result: CompletableDeferred<String>) {
        val callback = exchange.use {
            val valid = exchange.requestMethod == "GET" && exchange.requestURI.rawPath == redirect.rawPath &&
                exchange.requestHeaders.getFirst("Host") == redirect.rawAuthority &&
                exchange.remoteAddress.address.isLoopbackAddress && !result.isCompleted
            val query = exchange.requestURI.rawQuery
            val code = if (valid) DesktopGoogleDriveAuth.parseCallback(query, state) else null
            val accepted = code != null
            val successful = !code.isNullOrEmpty()
            val message = AndroidStrings[if (successful) "google_drive_browser_complete" else "google_drive_browser_rejected"]
            val bytes = message.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.set("Content-Type", "text/plain; charset=utf-8")
            exchange.responseHeaders.set("Cache-Control", "no-store")
            exchange.responseHeaders.set("Referrer-Policy", "no-referrer")
            exchange.sendResponseHeaders(if (successful) 200 else 400, bytes.size.toLong())
            exchange.responseBody.write(bytes)
            when {
                !accepted -> null
                code.isNullOrEmpty() -> "" // valid state and user refusal
                else -> "$DESKTOP_COMICK_REDIRECT?$query"
            }
        }
        when {
            callback == null -> Unit
            callback.isEmpty() -> result.completeExceptionally(OAuthFailure(DesktopComicKAccount.Failure.CALLBACK))
            else -> result.complete(callback)
        }
    }
}
