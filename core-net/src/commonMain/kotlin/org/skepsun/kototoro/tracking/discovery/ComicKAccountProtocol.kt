package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import org.kotlincrypto.hash.sha2.SHA256
import kotlin.io.encoding.Base64

/**
 * Local compatibility key, not a provider ID. Current ComicK/Mihon HIDs have eight URL-safe characters.
 * The sentinel makes every string of 1..10 URL-safe characters bijective to a positive Long (including
 * leading 'A's). Larger documented HIDs cannot fit the legacy numeric schema: fail visibly instead of
 * truncating, hashing, conflating entries or sending a numeric ID. Keep the raw HID in cached/exported rows.
 */
object ComicKTitleId {
    private const val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    fun isSupported(hid: String): Boolean = hid.length in 1..10 && hid.all { it in alphabet }

    fun encode(hid: String): Long {
        require(isSupported(hid)) { "Unsupported ComicK title identifier format" }
        return hid.fold(1L) { acc, char -> (acc shl 6) or alphabet.indexOf(char).toLong() }
    }

    fun decode(id: Long): String {
        require(id > 1) { "Invalid ComicK local identifier" }
        var value = id
        val output = StringBuilder()
        while (value > 1 && output.length < 10) {
            output.append(alphabet[(value and 63).toInt()])
            value = value ushr 6
        }
        require(value == 1L && output.isNotEmpty()) { "Invalid ComicK local identifier" }
        return output.reverse().toString()
    }
}

class ComicKOAuthConfig(val clientId: String = ComicKOAuth.CLIENT_ID, val redirect: String = ComicKOAuth.REDIRECT_URI) {
    init {
        require(clientId.isNotBlank())
        require(redirect == ComicKOAuth.REDIRECT_URI || redirect == ComicKOAuth.DESKTOP_REDIRECT_URI)
    }
}

object ComicKOAuth {
    const val CLIENT_ID = "MgYnVkEdzXyKlMgnQplInujilDuQeVVI"
    const val REDIRECT_URI = "org.skepsun.kototoro:/oauth/comick"
    const val DESKTOP_REDIRECT_URI = "http://127.0.0.1:30337/oauth/comick"
    const val RESOURCE = "https://api.comick.dev/integrations/v1"
    const val ENDPOINT = "https://comick.dev/api/auth/oauth2"
    const val SCOPES = "library:read library:write offline_access"
    private val verifierPattern = Regex("[A-Za-z0-9._~-]{43,128}")

    fun url(config: ComicKOAuthConfig, state: String, verifier: String): String {
        require(state.length >= 22 && verifierPattern.matches(verifier))
        return URLBuilder("$ENDPOINT/authorize").apply {
            parameters.append("response_type", "code")
            parameters.append("client_id", config.clientId)
            parameters.append("redirect_uri", config.redirect)
            parameters.append("resource", RESOURCE)
            parameters.append("scope", SCOPES)
            parameters.append("state", state)
            parameters.append("code_challenge", Base64.UrlSafe.encode(SHA256().digest(verifier.encodeToByteArray())).trimEnd('='))
            parameters.append("code_challenge_method", "S256")
        }.buildString()
    }

    /** The host must additionally consume one unexpired pending attempt, never resume an old callback. */
    fun callback(config: ComicKOAuthConfig, callback: String, expectedState: String): String {
        require(expectedState.length >= 22 && callback.substringBefore('?') == config.redirect && '#' !in callback)
        val params = parseQueryString(callback.substringAfter('?', ""))
        require(params.getAll("state") == listOf(expectedState) && params.getAll("error") == null)
        return requireNotNull(params.getAll("code")?.singleOrNull()?.takeIf(String::isNotBlank))
    }

    internal fun codeForm(config: ComicKOAuthConfig, code: String, verifier: String): Map<String, String> {
        require(code.isNotBlank() && verifierPattern.matches(verifier))
        return mapOf("grant_type" to "authorization_code", "code" to code, "redirect_uri" to config.redirect,
            "code_verifier" to verifier, "resource" to RESOURCE, "client_id" to config.clientId)
    }
}

/**
 * True only when the token endpoint cannot have consumed the rotating refresh token: the connection was never
 * established ([neverConnected] recognizes the platform's own errors) or the server turned the request away
 * unprocessed. Anything ambiguous, such as a read timeout, must not lead to replaying that token.
 */
fun isComicKRefreshUnsent(error: Throwable, neverConnected: (Throwable) -> Boolean): Boolean {
    if (error is ResponseException) {
        return error.response.status == HttpStatusCode.TooManyRequests ||
            error.response.status == HttpStatusCode.ServiceUnavailable
    }
    return generateSequence(error) { it.cause }.take(8).any { it is ConnectTimeoutException || neverConnected(it) }
}

/** Authenticated official Library API only. No bearer token may follow redirects or be sent to a caller-provided URL. */
class ComicKAccountProtocol(parent: HttpClient, private val config: ComicKOAuthConfig = ComicKOAuthConfig()) {
    private val client = parent.config { followRedirects = false }
    private val mutex = Mutex()
    // Each paging cursor belongs to the exact current account + media kind + status query.
    private data class CursorKey(val account: String, val kind: String, val status: String, val page: Int)
    private val cursors = mutableMapOf<CursorKey, String?>()

    suspend fun authorize(code: String, verifier: String): TrackingSession =
        profile(token(ComicKOAuth.codeForm(config, code, verifier)))

    suspend fun profile(session: TrackingSession): TrackingSession {
        requireSession(session, identified = false)
        val row = requireNotNull(json("${ComicKOAuth.RESOURCE}/me", session))
        val user = requireNotNull(row.str("id")?.takeIf { UUID.matches(it) }) { "ComicK account identity is invalid" }
        require(session.userId.isEmpty() || session.userId == user) { "ComicK account changed" }
        return session.copy(userId = user, username = row.str("username")?.takeIf(String::isNotBlank) ?: user,
            avatarUrl = row.str("avatar_url")?.let(::comickHttpsUrl))
    }

    /** Host serializes and durably replaces rotated credentials before using any other API request. */
    suspend fun refresh(session: TrackingSession): TrackingSession = mutex.withLock {
        requireSession(session)
        val previous = requireNotNull(session.refreshToken)
        val result = token(mapOf("grant_type" to "refresh_token", "refresh_token" to previous,
            "client_id" to config.clientId, "resource" to ComicKOAuth.RESOURCE), previousScopes = session.grantedScopes)
        val replacement = requireNotNull(result.refreshToken?.takeIf { it != previous }) { "Missing rotated ComicK refresh token" }
        session.copy(accessToken = result.accessToken, refreshToken = replacement, grantedScopes = result.grantedScopes)
    }

    suspend fun revoke(session: TrackingSession) {
        requireSession(session)
        var failure: Exception? = null
        for ((token, hint) in listOfNotNull(session.refreshToken?.let { it to "refresh_token" },
            session.accessToken to "access_token")) {
            try {
                client.request("${ComicKOAuth.ENDPOINT}/revoke") {
                    expectSuccess = true
                    method = HttpMethod.Post
                    header("Accept", "application/json")
                    setBody(form(mapOf("token" to token, "token_type_hint" to hint, "client_id" to config.clientId)))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                if (failure == null) failure = e
            }
        }
        mutex.withLock { cursors.keys.removeAll { it.account == session.userId } }
        failure?.let { throw it }
    }

    suspend fun search(session: TrackingSession, query: String, kind: String): TrackingPage {
        requireSession(session)
        val text = query.trim().take(100)
        if (text.length < 2) return TrackingPage(emptyList(), false)
        val row = requireNotNull(json("${ComicKOAuth.RESOURCE}/titles", session, params = mapOf(
            "q" to text, "media_type" to mediaType(kind), "limit" to "20")))
        val items = row.arr("data").map { it.jsonObject }.filter(::representable).map { comickItem(it, kind) }
        return TrackingPage(items.distinctBy { it.remoteId }, false)
    }

    suspend fun details(session: TrackingSession, id: Long, kind: String): TrackingMetadata {
        requireSession(session)
        val row = requireNotNull(json("${ComicKOAuth.RESOURCE}/titles/${ComicKTitleId.decode(id)}", session))
        return comickItem(row.obj("data"), kind).also { require(it.remoteId == id) }
    }

    suspend fun entry(session: TrackingSession, id: Long, kind: String? = null): TrackingEntry? {
        requireSession(session)
        val row = json(entryUrl(id), session, missing = true)?.obj("data") ?: return null
        return parseEntry(row, id, kind)
    }

    suspend fun collection(session: TrackingSession, kind: String, status: String, page: Int): TrackingAccountPage =
        mutex.withLock {
            requireSession(session)
            require(page in 1..1500)
            val statusNumber = if (status == "ALL") null else wireStatus(status)
            val params = mapOf("media_type" to mediaType(kind), "limit" to "20") +
                listOfNotNull(statusNumber?.let { "status" to it.toString() }).toMap()
            val key = CursorKey(session.userId, kind, status, page)
            if (page == 1) cursors.keys.removeAll { it.account == session.userId && it.kind == kind && it.status == status }
            var currentPage = if (page == 1 || key !in cursors) 1 else page
            var cursor = if (currentPage == 1) null else cursors[key]
            if (currentPage > 1 && cursor == null) return@withLock TrackingAccountPage(emptyList(), false)
            while (true) {
                val row = requireNotNull(json("${ComicKOAuth.RESOURCE}/me/library", session,
                    params = params + listOfNotNull(cursor?.let { "cursor" to it }).toMap()))
                require(row["data"] is JsonArray && "next_cursor" in row) { "Invalid ComicK collection page" }
                val items = row.arr("data").map { it.jsonObject }.filter(::representable).map { data ->
                    val item = comickItem(data, kind)
                    val entry = parseEntry(data, item.remoteId, kind)
                    require(status == "ALL" || entry.status == status) { "ComicK returned an unexpected library status" }
                    TrackingCollectionItem(item, entry)
                }.distinctBy { it.item.remoteId }
                val next = row.str("next_cursor")?.takeIf(String::isNotBlank)
                require(next == null || next != cursor) { "ComicK cursor repeated" }
                cursors[CursorKey(session.userId, kind, status, currentPage + 1)] = next
                if (currentPage == page) return@withLock TrackingAccountPage(items, next != null)
                if (next == null) return@withLock TrackingAccountPage(emptyList(), false)
                cursor = next
                currentPage += 1
            }
            @Suppress("UNREACHABLE_CODE")
            error("Invalid ComicK page")
        }

    /** Only explicit fields may change. A missing progress or rating value means preserve server state. */
    suspend fun edit(session: TrackingSession, id: Long, status: String? = null, score: Float? = null,
        progress: String? = null, volume: String? = null, existing: Boolean = true,
        expectedEntry: TrackingEntry? = null, checkExpected: Boolean = false): TrackingEntry? = mutex.withLock {
        requireSession(session)
        val remote = entry(session, id)
        if (checkExpected) check(remote == expectedEntry) { "ComicK library entry changed; review before retrying" }
        if (!existing && remote != null) return@withLock remote
        if (existing && remote == null) return@withLock null
        require(progress != null || volume == null)
        require(progress == null || progress.isNotBlank() && progress.length <= 128)
        require(volume == null || volume.isNotBlank() && volume.length <= 128)
        if (score != null && score != remote?.score) {
            require(score.isFinite() && score in 0f..10f && score == score.toInt().toFloat()) { "ComicK ratings must be whole numbers" }
        }
        // Omitting volume in the API payload could clear a previously saved volume. Until callers
        // expose an explicit clear-volume choice, keep it unchanged when only the number is edited.
        val targetVolume = volume ?: remote?.rawVolume
        val body = buildJsonObject {
            if (status != null && status != remote?.status) put("status", wireStatus(status))
            if (score != null && score != remote?.score) put("rating", if (score == 0f) JsonNull else JsonPrimitive(score.toInt()))
            if (progress != null && (progress != remote?.rawProgress || targetVolume != remote?.rawVolume)) {
                put("progress", buildJsonObject {
                    put("number", progress)
                    if (targetVolume != null) put("volume", targetVolume)
                })
            }
        }
        if (remote != null && body.isEmpty()) return@withLock remote
        if (remote == null) require(status != null)
        require(session.canWriteComick) { "ComicK library write permission was not granted" }
        val response = requireNotNull(json(entryUrl(id), session, method = if (remote == null) HttpMethod.Put else HttpMethod.Patch, body = body))
        parseEntry(response.obj("data"), id)
    }

    private suspend fun token(fields: Map<String, String>, previousScopes: String? = null): TrackingSession {
        val data = client.request("${ComicKOAuth.ENDPOINT}/token") {
            expectSuccess = true
            method = HttpMethod.Post
            header("Accept", "application/json")
            setBody(form(fields))
        }.bodyAsText().let { Json.parseToJsonElement(it).jsonObject }
        require(data.str("token_type").equals("Bearer", true))
        val scope = data.str("scope") ?: previousScopes
        require(scope.orEmpty().split(' ').contains("library:read"))
        return TrackingSession(PublicTrackingSite.COMICK.id,
            requireNotNull(data.str("access_token")?.takeIf(String::isNotBlank)),
            data.str("refresh_token")?.takeIf(String::isNotBlank), grantedScopes = scope)
    }

    private suspend fun json(url: String, session: TrackingSession, method: HttpMethod = HttpMethod.Get,
        params: Map<String, String> = emptyMap(), body: JsonObject? = null, missing: Boolean = false): JsonObject? {
        require(url.startsWith("${ComicKOAuth.RESOURCE}/"))
        return try {
            client.request(url) {
                expectSuccess = true
                this.method = method
                bearerAuth(session.accessToken)
                header("Accept", "application/json")
                params.forEach { (k, v) -> parameter(k, v) }
                if (body != null) { contentType(ContentType.Application.Json); setBody(body.toString()) }
            }.bodyAsText().let { Json.parseToJsonElement(it).jsonObject }
        } catch (e: ClientRequestException) {
            if (missing && e.response.status == HttpStatusCode.NotFound) null else throw e
        }
    }

    private fun requireSession(session: TrackingSession, identified: Boolean = true) {
        require(session.service == PublicTrackingSite.COMICK.id && session.accessToken.isNotBlank())
        require(!identified || UUID.matches(session.userId))
        require(session.grantedScopes.orEmpty().split(' ').contains("library:read"))
    }

    /** A title whose HID has no local key can never be linked; it must not make the rest of a list unavailable. */
    private fun representable(row: JsonObject) = row.str("hid")?.let(ComicKTitleId::isSupported) != false

    private fun form(fields: Map<String, String>) = FormDataContent(Parameters.build {
        fields.forEach { (k, v) -> append(k, v) }
    })

    private fun entryUrl(id: Long) = "${ComicKOAuth.RESOURCE}/me/library/${ComicKTitleId.decode(id)}"

    companion object {
        private val UUID = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
        internal fun mediaType(kind: String): String = when (kind) { "MANGA" -> "manga"; "VIDEO" -> "anime"; else -> error("ComicK does not support this media kind") }
        internal fun wireStatus(status: String) = when (status) {
            "READING" -> 1; "COMPLETED" -> 2; "ON_HOLD" -> 3; "DROPPED" -> 4; "PLANNED" -> 5
            else -> error("Unsupported ComicK status")
        }
        internal fun parseEntry(row: JsonObject, expectedId: Long, kind: String? = null): TrackingEntry {
            val hid = requireNotNull(row.str("hid"))
            require(ComicKTitleId.encode(hid) == expectedId)
            val media = row.str("media_type")
            require(media in setOf("manga", "anime") && (kind == null || media == mediaType(kind)))
            val status = when (row.integer("status")) {
                1 -> "READING"; 2 -> "COMPLETED"; 3 -> "ON_HOLD"; 4 -> "DROPPED"; 5 -> "PLANNED"
                else -> error("Invalid ComicK library status")
            }
            val progressValue = row["progress"]
            require(progressValue == null || progressValue == JsonNull || progressValue is JsonObject)
            val progress = progressValue as? JsonObject
            fun raw(key: String): String? {
                val value = progress?.get(key)
                if (value == null || value == JsonNull) return null
                require(value is JsonPrimitive && value.isString) { "ComicK progress must be a string" }
                return value.content
            }
            val rawNumber = raw("number")
            val rawVolume = raw("volume")
            require(progress == null || progress.str("unit") == if (media == "anime") "episode" else "chapter")
            val score = row.decimal("rating") ?: 0f
            require(score.isFinite() && score in 0f..10f)
            // Legacy integer slots are inert, never used for ComicK progress display or writes.
            return TrackingEntry(expectedId, status = status, score = score, rawHid = hid,
                rawProgress = rawNumber, rawVolume = rawVolume)
        }
    }
}
