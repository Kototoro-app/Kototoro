package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.kotlincrypto.hash.sha2.SHA256
import kotlin.io.encoding.Base64
import kotlin.math.roundToInt

/**
 * Credential-free configuration for a registered native public client. No default registration: each host must
 * provide the exact redirect it registered, keep the original verifier/pending state, and use secure session storage.
 */
internal class MangaBakaOAuthConfig(val clientId: String, val redirect: String) {
    init {
        require(clientId.isNotBlank())
        val url = Url(redirect)
        require("://" in redirect && url.host.isNotBlank() && url.protocol != URLProtocol.HTTP &&
            url.user == null && url.password == null && url.fragment.isEmpty() && url.parameters.isEmpty())
    }
}

internal object MangaBakaOAuth {
    const val scopes = "openid profile library.read library.write offline_access"
    private val verifierPattern = Regex("[A-Za-z0-9._~-]{43,128}")
    private const val AUTHORIZE = "https://mangabaka.org/auth/oauth2/authorize"

    fun url(config: MangaBakaOAuthConfig, state: String, verifier: String): String {
        require(state.length >= 22 && verifierPattern.matches(verifier))
        val challenge = Base64.UrlSafe.encode(SHA256().digest(verifier.encodeToByteArray())).trimEnd('=')
        return URLBuilder(AUTHORIZE).apply {
            parameters.append("client_id", config.clientId)
            parameters.append("redirect_uri", config.redirect)
            parameters.append("response_type", "code")
            parameters.append("scope", scopes)
            parameters.append("state", state)
            parameters.append("code_challenge", challenge)
            parameters.append("code_challenge_method", "S256")
        }.buildString()
    }

    /** Host consumes the pending flow once and checks its age; reject conflicting/duplicate callback parameters. */
    fun callback(config: MangaBakaOAuthConfig, callback: String, expectedState: String): String {
        require(expectedState.length >= 22 && callback.substringBefore('?') == config.redirect)
        val url = Url(callback)
        require(url.fragment.isEmpty() && url.parameters.getAll("iss") == listOf("https://mangabaka.org/auth") &&
            url.parameters.getAll("state") == listOf(expectedState) &&
            url.parameters.getAll("error") == null)
        return requireNotNull(url.parameters.getAll("code")?.singleOrNull()?.takeIf(String::isNotBlank))
    }

    fun codeForm(config: MangaBakaOAuthConfig, code: String, verifier: String): Map<String, String> {
        require(code.isNotBlank() && verifierPattern.matches(verifier))
        return mapOf("grant_type" to "authorization_code", "code" to code, "client_id" to config.clientId,
            "redirect_uri" to config.redirect, "code_verifier" to verifier)
    }
}

/** Internal protocol groundwork, not an enabled provider. HTTP routes never accept a server-returned URL. */
internal class MangaBakaAccountProtocol(parent: HttpClient, private val config: MangaBakaOAuthConfig) {
    private val client = parent.config { followRedirects = false }
    private val catalog = MangaBakaCatalog(parent)

    suspend fun authorize(code: String, verifier: String): TrackingSession {
        val candidate = token(MangaBakaOAuth.codeForm(config, code, verifier))
        return profile(candidate)
    }

    /** Caller serializes per account and durably replaces Keychain state before retrying any request. */
    suspend fun refresh(current: TrackingSession): TrackingSession {
        requireSession(current)
        val refresh = requireNotNull(current.refreshToken)
        val updated = token(mapOf("grant_type" to "refresh_token", "refresh_token" to refresh, "client_id" to config.clientId))
        // The authenticated refresh grant is already bound to this identity; no profile request may
        // delay persistence after the provider has invalidated the current refresh token.
        val replacement = requireNotNull(updated.refreshToken?.takeIf { it != refresh })
        return current.copy(accessToken = updated.accessToken, refreshToken = replacement)
    }

    private suspend fun token(parameters: Map<String, String>): TrackingSession {
        val data = requireNotNull(json("https://mangabaka.org/auth/oauth2/token", HttpMethod.Post,
            form = parameters))
        require(data.str("token_type").equals("Bearer", ignoreCase = true))
        val returnedScopes = data.str("scope")?.split(' ')?.toSet()
        require(returnedScopes == null || MangaBakaOAuth.scopes.split(' ').all(returnedScopes::contains))
        return TrackingSession(SERVICE, requireNotNull(data.str("access_token")), data.str("refresh_token"))
    }

    private suspend fun profile(session: TrackingSession): TrackingSession {
        val data = requireNotNull(json("https://mangabaka.org/auth/oauth2/userinfo", session = session))
        val subject = requireNotNull(data.str("sub")?.takeIf { it.toLongOrNull()?.let { id -> id > 0 } == true })
        return session.copy(userId = subject, username = data.str("preferred_username") ?: data.str("name") ?: subject)
    }

    suspend fun entry(session: TrackingSession, seriesId: Long): TrackingEntry? {
        requireSession(session)
        val data = json(entryUrl(seriesId), session = session, missing = true)?.obj("data") ?: return null
        return parseEntry(session, seriesId, data)
    }

    private fun parseEntry(session: TrackingSession, seriesId: Long, data: JsonObject): TrackingEntry {
        require(data.number("series_id") == seriesId && data.str("user_id") == session.userId)
        val entryId = requireNotNull(data.integer("id")?.takeIf { it > 0 })
        val progress = data.str("progress_chapter")?.toDoubleOrNull() ?: 0.0
        require(progress.isFinite() && progress in 0.0..10_000.0)
        val score = data.integer("rating") ?: 0
        require(score in 0..100)
        val state = data.str("state")
        return TrackingEntry(seriesId, entryId.toLong(), localState(state), progress.toInt(), score / 10f,
            data.str("note").orEmpty(), state)
    }

    /** One remote page, without importing account data or following externally supplied URLs with credentials. */
    suspend fun collection(session: TrackingSession, kind: String, status: String, page: Int): MangaBakaCollectionPage {
        requireSession(session)
        require(page in 1..10_000)
        val types = when (kind) {
            "NOVEL" -> listOf("novel")
            "MANGA" -> listOf("manga", "manhwa", "manhua", "oel", "other")
            else -> error("MangaBaka does not support this media kind")
        }
        val states = if (status == "PLANNED") listOf("plan_to_read", "considering") else listOf(wireState(status))
        val params = listOf("page" to "$page", "limit" to "20") + types.map { "type" to it } +
            states.map { "state" to it } + listOf("content_rating" to "safe", "content_rating" to "suggestive")
        val root = requireNotNull(json("https://api.mangabaka.org/v2/my/library", session = session, params = params))
        val entries = root.arr("data").mapNotNull { raw ->
            val row = raw as? JsonObject ?: return@mapNotNull null
            val item = catalog.item(row.obj("series")) ?: return@mapNotNull null
            if (item.mediaKind != kind) return@mapNotNull null
            val entry = parseEntry(session, item.remoteId, row.obj("entry"))
            if (entry.status != status) return@mapNotNull null
            TrackingCollectionItem(item, entry)
        }.distinctBy { it.item.remoteId }
        val pagination = requireNotNull(root["pagination"] as? JsonObject)
        require("next" in pagination)
        return MangaBakaCollectionPage(entries, page < 10_000 && !pagination.str("next").isNullOrBlank())
    }

    /** A manual edit changes only explicit fields; unlike a progress sync, it may intentionally reset a field. */
    suspend fun edit(session: TrackingSession, seriesId: Long, status: String? = null, score: Float? = null,
        note: String? = null, progress: Int? = null): TrackingEntry? {
        require(progress == null || progress in 0..10_000)
        require(score == null || (score.isFinite() && score in 0f..10f))
        val remote = entry(session, seriesId) ?: return null
        val changes = buildJsonObject {
            if (status != null && status != remote.status) put("state", wireState(status))
            if (progress != null && progress != remote.progress) put("progress_chapter", progress)
            if (score != null) {
                val rating = (score * 10).roundToInt()
                if (rating != (remote.score * 10).roundToInt()) put("rating", if (rating == 0) JsonNull else JsonPrimitive(rating))
            }
            if (note != null && note != remote.note) put("note", if (note.isEmpty()) JsonNull else JsonPrimitive(note))
        }
        if (changes.isEmpty()) return remote
        acknowledge(json(entryUrl(seriesId), HttpMethod.Patch, session, changes))
        return entry(session, seriesId)
    }

    suspend fun create(session: TrackingSession, value: TrackingEntry): TrackingEntry {
        require(value.progress in 0..10_000 && value.score.isFinite() && value.score in 0f..10f)
        entry(session, value.remoteId)?.let { return it }
        acknowledge(json(entryUrl(value.remoteId), HttpMethod.Post, session, buildJsonObject {
            put("state", wireState(value.status))
            if (value.progress > 0) put("progress_chapter", value.progress)
            if (value.score > 0f) put("rating", (value.score * 10).roundToInt())
            if (value.note.isNotEmpty()) put("note", value.note)
        }))
        return requireNotNull(entry(session, value.remoteId))
    }

    suspend fun revoke(session: TrackingSession) {
        requireSession(session)
        val refresh = requireNotNull(session.refreshToken)
        val form = Parameters.build {
            append("token", refresh)
            append("token_type_hint", "refresh_token")
            append("client_id", config.clientId)
        }
        val response = client.request("https://mangabaka.org/auth/oauth2/revoke") {
            expectSuccess = false
            method = HttpMethod.Post
            setBody(FormDataContent(form))
        }
        if (!response.status.isSuccess()) throw MangaBakaAccountHttpException(response.status.value)
    }

    private fun wireState(status: String): String = when (status) {
        "PLANNED" -> "plan_to_read"
        "READING" -> "reading"
        "RE_READING" -> "rereading"
        "ON_HOLD" -> "paused"
        "COMPLETED" -> "completed"
        "DROPPED" -> "dropped"
        else -> error("Unknown tracking status")
    }

    /** Refresh remote state first. Automatic progress never creates entries, patches other fields, or regresses. */
    suspend fun advance(session: TrackingSession, seriesId: Long, chapter: Int): Boolean {
        require(chapter in 1..10_000)
        val remote = entry(session, seriesId) ?: return false
        if (chapter <= remote.progress) return false
        acknowledge(json(entryUrl(seriesId), HttpMethod.Patch, session, buildJsonObject { put("progress_chapter", chapter) }))
        return true
    }

    private fun localState(state: String?): String = when (state) {
        "reading" -> "READING"
        "rereading" -> "RE_READING"
        "paused" -> "ON_HOLD"
        "completed" -> "COMPLETED"
        "dropped" -> "DROPPED"
        "considering", "plan_to_read", null -> "PLANNED"
        else -> error("Unknown MangaBaka library status")
    }

    private fun acknowledge(data: JsonObject?) {
        check(data?.get("data") == JsonPrimitive(true)) { "MangaBaka did not save the library update" }
    }

    private fun entryUrl(seriesId: Long): String {
        require(seriesId in 1..Int.MAX_VALUE.toLong())
        return "https://api.mangabaka.org/v1/my/library/$seriesId"
    }

    private fun requireSession(session: TrackingSession) {
        require(session.service == SERVICE && session.userId.toLongOrNull()?.let { it > 0 } == true &&
            session.accessToken.isNotBlank())
    }

    private suspend fun json(url: String, verb: HttpMethod = HttpMethod.Get, session: TrackingSession? = null,
        body: JsonObject? = null, form: Map<String, String>? = null, missing: Boolean = false,
        params: List<Pair<String, String>> = emptyList()): JsonObject? {
        val response = client.request(url) {
            expectSuccess = false
            method = verb
            params.forEach { (name, value) -> this.url.parameters.append(name, value) }
            session?.let { bearerAuth(it.accessToken) }
            if (body != null) { contentType(ContentType.Application.Json); setBody(body.toString()) }
            if (form != null) setBody(FormDataContent(Parameters.build { form.forEach { (key, value) -> append(key, value) } }))
        }
        if (missing && response.status == HttpStatusCode.NotFound) return null
        if (!response.status.isSuccess()) throw MangaBakaAccountHttpException(response.status.value)
        return Json.parseToJsonElement(response.bodyAsText()).jsonObject
    }

    private companion object {
        const val SERVICE = 8
    }
}

internal data class MangaBakaCollectionPage(val items: List<TrackingCollectionItem>, val hasMore: Boolean)

class MangaBakaAccountHttpException(val status: Int) : IllegalStateException("MangaBaka HTTP $status")

/**
 * The host owns one secure record for service 8. [beginRotation] atomically changes an expected readable session
 * to a durable pending marker; [load] must never yield that retired candidate after a process restart.
 * [finishRotation] atomically replaces the matching marker with the replacement session, or throws.
 * No recovery path may replay the refresh token from a pending record; initiate a new browser sign-in instead.
 */
interface MangaBakaRotationStore {
    suspend fun load(): TrackingSession?
    suspend fun beginRotation(expected: TrackingSession)
    suspend fun finishRotation(replacement: TrackingSession)
}

/** One instance per credential slot; a provider-specific durability contract, not a change to other trackers. */
class MangaBakaSessionCoordinator(
    private val store: MangaBakaRotationStore,
    private val refresh: suspend (TrackingSession) -> TrackingSession,
) {
    private val mutex = Mutex()

    suspend fun <T> withSession(operation: suspend (TrackingSession) -> T): T = mutex.withLock {
        val current = requireNotNull(store.load()) { "Reconnect MangaBaka" }
        require(current.service == PublicTrackingSite.MANGABAKA.id)
        try {
            operation(current)
        } catch (failure: MangaBakaAccountHttpException) {
            if (failure.status != 401 || current.refreshToken.isNullOrBlank()) throw failure
            store.beginRotation(current)
            val replacement = refresh(current)
            require(replacement.service == current.service && replacement.userId == current.userId &&
                !replacement.accessToken.isBlank() && !replacement.refreshToken.isNullOrBlank() &&
                replacement.refreshToken != current.refreshToken)
            store.finishRotation(replacement)
            operation(replacement)
        }
    }
}
