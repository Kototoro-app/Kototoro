package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.*
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.client.plugins.ResponseException
import io.ktor.client.statement.HttpResponse
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.math.roundToInt

data class TrackingClientConfig(val clientId: String, val clientSecret: String = "")

@Serializable
data class TrackingSession(
    val service: Int,
    val accessToken: String,
    val refreshToken: String? = null,
    val userId: String = "",
    val username: String = "",
    val avatarUrl: String? = null,
    val accountHandle: String? = null,
    /** Explicit provider grant. Do not infer a write grant from the requested scope. */
    val grantedScopes: String? = null,
) {
    val canWriteComick: Boolean get() = service == PublicTrackingSite.COMICK.id &&
        grantedScopes.orEmpty().split(' ').contains("library:write")
}

/** Scores use 0..10; statuses use stable names, independent of a site's wire representation. */
data class TrackingEntry(
    val remoteId: Long,
    val entryId: Long = remoteId,
    val status: String = "PLANNED",
    val progress: Int = 0,
    val score: Float = 0f,
    val note: String = "",
    val remoteStatus: String? = null,
    val rawHid: String? = null,
    /** ComicK chapter/episode number and volume are opaque nullable strings, not integer counts. */
    val rawProgress: String? = null,
    val rawVolume: String? = null,
)

data class TrackingCollectionItem(val item: TrackingMetadata, val entry: TrackingEntry)
data class TrackingAccountPage(val items: List<TrackingCollectionItem>, val hasMore: Boolean)

/** Account protocol, isolated from Keychain, UI and local source identities. */
class TrackingAccountApi(private val client: HttpClient, private val configs: Map<Int, TrackingClientConfig>,
    mangaBakaClientId: String? = null, mangaBakaRedirect: String? = null, private val titleLanguage: () -> String? = { null },
    comickClientId: String = ComicKOAuth.CLIENT_ID, comickRedirect: String = ComicKOAuth.REDIRECT_URI) {
    private val comickConfig = ComicKOAuthConfig(comickClientId, comickRedirect)
    private val comick by lazy { ComicKAccountProtocol(client, comickConfig) }

    suspend fun authorizeComickCallback(callback: String, state: String, verifier: String): TrackingSession =
        comick.authorize(ComicKOAuth.callback(comickConfig, callback, state), verifier)

    suspend fun revokeComick(session: TrackingSession) = comick.revoke(session)

    suspend fun comickCollectionPage(session: TrackingSession, kind: String, status: String, page: Int): TrackingAccountPage =
        comick.collection(session, kind, status, page)

    suspend fun editComick(session: TrackingSession, id: Long, status: String? = null, score: Float? = null,
        progress: String? = null, volume: String? = null, existing: Boolean = true,
        expectedEntry: TrackingEntry? = null, checkExpected: Boolean = false): TrackingEntry? =
        comick.edit(session, id, status, score, progress, volume, existing, expectedEntry, checkExpected)

    suspend fun comickSearch(session: TrackingSession, query: String, kind: String): TrackingPage =
        comick.search(session, query, kind)

    suspend fun comickDetails(session: TrackingSession, id: Long, kind: String): TrackingMetadata =
        comick.details(session, id, kind)
    private val mangaBakaConfig = if (mangaBakaClientId != null && mangaBakaRedirect != null)
        MangaBakaOAuthConfig(mangaBakaClientId, mangaBakaRedirect) else null
    private val mangaBaka by lazy { MangaBakaAccountProtocol(client, requireNotNull(mangaBakaConfig)) }

    suspend fun authorizeMangaBakaCallback(callback: String, state: String, verifier: String): TrackingSession =
        mangaBaka.authorize(MangaBakaOAuth.callback(requireNotNull(mangaBakaConfig), callback, state), verifier)

    suspend fun revokeMangaBaka(session: TrackingSession) = mangaBaka.revoke(session)

    suspend fun mangaBakaCollectionPage(session: TrackingSession, kind: String, status: String, page: Int): TrackingAccountPage {
        val result = mangaBaka.collection(session, kind, status, page)
        return TrackingAccountPage(result.items, result.hasMore)
    }

    suspend fun rateMangaBaka(session: TrackingSession, seriesId: Long, score: Float): TrackingEntry? =
        mangaBaka.edit(session, seriesId, score = score)

    private val catalog = PublicTrackingApi(client, configs.mapValues { it.value.clientId }, titleLanguage = titleLanguage)
    private val resolvedBangumiHandles = mutableMapOf<String, String>()
    fun wireStatus(service: Int, status: String, kind: String): String = status(service, status, kind)
    /**
     * The browser sign-in page. Suspends because TMDB first needs a request token from its API; the token comes back
     * as the redirect's `request_token`, which is then the `code` for [authorize].
     */
    suspend fun authorizationUrl(service: Int, state: String, verifier: String): String {
        if (service == 11) return ComicKOAuth.url(comickConfig, state, verifier)
        if (service == 8) return MangaBakaOAuth.url(requireNotNull(mangaBakaConfig), state, verifier)
        if (service == TMDB) {
            val token = requireNotNull(tmdb(null, "/authentication/token/new").str("request_token")) { "网站未返回有效授权" }
            return "$TMDB_WEB/authenticate/$token?redirect_to=${redirect(TMDB)}"
        }
        val (base, _) = oauthEndpoints(service)
        val config = config(service)
        return URLBuilder(base).apply {
            parameters.append("client_id", config.clientId)
            parameters.append("redirect_uri", redirect(service))
            parameters.append("response_type", "code")
            parameters.append("state", state)
            if (service == 1) parameters.append("scope", "user_rates")
            if (service == 3) {
                parameters.append("code_challenge", verifier)
                parameters.append("code_challenge_method", "plain")
            }
        }.buildString()
    }

    suspend fun authorize(service: Int, code: String, verifier: String): TrackingSession {
        require(code.isNotBlank())
        require(service != 11) { "ComicK requires a verified native OAuth callback" }
        if (service == TMDB) {
            // The approved request token becomes a permanent session; TMDB sessions have no refresh token.
            val data = tmdb(null, "/authentication/session/new", "POST",
                body = buildJsonObject { put("request_token", code) })
            check(data["success"]?.jsonPrimitive?.booleanOrNull != false) { "网站未接受本次授权" }
            return identify(TrackingSession(TMDB, requireNotNull(data.str("session_id")) { "网站未返回有效授权" }))
        }
        val (_, endpoint) = oauthEndpoints(service)
        val cfg = config(service)
        val params = mapOf("grant_type" to "authorization_code", "client_id" to cfg.clientId,
            "redirect_uri" to redirect(service), "code" to code) +
            if (service == 3) mapOf("code_verifier" to verifier) else mapOf("client_secret" to cfg.clientSecret)
        val data = tokenRequest(endpoint, params, service == 7)
        return identify(tokenSession(service, data))
    }

    suspend fun login(service: Int, username: String, password: String): TrackingSession {
        require(username.isNotBlank() && password.isNotEmpty())
        val data = when (service) {
            4 -> tokenRequest("https://kitsu.app/api/oauth/token", mapOf("grant_type" to "password",
                "username" to username, "password" to password))
            6 -> request("https://api.mangaupdates.com/v1/account/login", "PUT", body = buildJsonObject {
                put("username", username); put("password", password)
            }).jsonObject
            else -> error("此网站使用浏览器授权")
        }
        val token = if (service == 6) data.obj("context").str("session_token") ?: data.str("session_token") else data.str("access_token")
        return identify(TrackingSession(service, requireNotNull(token) { "登录失败，请检查账号和密码" }, data.str("refresh_token")))
    }

    suspend fun connectToken(service: Int, token: String): TrackingSession {
        require(token.isNotBlank())
        return identify(TrackingSession(service, token.trim()))
    }

    suspend fun refresh(session: TrackingSession): TrackingSession {
        if (session.service == 11) return comick.refresh(session)
        if (session.service == 8) return mangaBaka.refresh(session)
        val token = session.refreshToken ?: error("授权已过期，请重新连接账号")
        val endpoint = if (session.service == 4) "https://kitsu.app/api/oauth/token" else oauthEndpoints(session.service).second
        val params = mutableMapOf("grant_type" to "refresh_token", "refresh_token" to token)
        if (session.service != 4) {
            val cfg = config(session.service)
            params["client_id"] = cfg.clientId
            if (session.service != 3) params["client_secret"] = cfg.clientSecret
        }
        val data = tokenRequest(endpoint, params)
        return tokenSession(session.service, data).copy(userId = session.userId, username = session.username,
            avatarUrl = session.avatarUrl, accountHandle = session.accountHandle,
            refreshToken = data.str("refresh_token") ?: token)
    }

    /** Re-reads the account's name and avatar with its current credentials. */
    suspend fun profile(session: TrackingSession): TrackingSession = identify(session)

    private suspend fun identify(session: TrackingSession): TrackingSession {
        if (session.service == 11) return comick.profile(session)
        val data = when (session.service) {
            1 -> request("https://shikimori.io/api/users/whoami", session = session).jsonObject
            2 -> graphql("query { Viewer { id name avatar { large medium } } }", session).obj("Viewer")
            3 -> request("https://api.myanimelist.net/v2/users/@me", session = session).jsonObject
            4 -> request("https://kitsu.app/api/edge/users", params = mapOf("filter[self]" to "true"), session = session)
                .jsonObject.arr("data").first().jsonObject.let { it.obj("attributes") + ("id" to it.getValue("id")) }.let(::JsonObject)
            5 -> request("https://api.bgm.tv/v0/me", session = session).jsonObject
            6 -> request("https://api.mangaupdates.com/v1/account/profile", session = session).jsonObject
            7 -> request("https://api.simkl.com/users/settings", session = session).jsonObject.let {
                JsonObject(it.obj("user") + ("id" to (it.obj("account")["id"] ?: JsonNull)))
            }
            TMDB -> return tmdbIdentify(session)
            else -> error("Unsupported account")
        }
        val id = requireNotNull(data.str("id") ?: data.str("user_id")) { "网站未返回账号身份" }
        require(id.toLongOrNull()?.let { it > 0 } == true) { "网站返回了无效的账号身份" }
        val avatar = when (session.service) {
            1 -> data.obj("image").str("x160") ?: data.str("avatar")
            2 -> data.obj("avatar").str("large") ?: data.obj("avatar").str("medium")
            3 -> data.str("picture")
            4 -> data.obj("avatar").str("large") ?: data.obj("avatar").str("medium") ?: data.obj("avatar").str("original")
            5 -> data.obj("avatar").str("large") ?: data.obj("avatar").str("medium") ?: data.obj("avatar").str("small")
            6 -> data.obj("avatar").str("url")
            7 -> data.str("avatar")
            else -> null
        }?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        val handle = if (session.service == 5) data.str("username")?.takeIf { it.isNotBlank() } else null
        if (handle != null) resolvedBangumiHandles[id] = handle
        return session.copy(
            userId = id,
            username = data.str("nickname") ?: data.str("name") ?: data.str("username") ?: id,
            avatarUrl = avatar,
            accountHandle = handle,
        )
    }

    /** Reads before writing, so connecting a work never resets existing progress or rating. */
    suspend fun entry(session: TrackingSession, id: Long, kind: String): TrackingEntry? {
        require(id > 0 && site(session).supports(if (kind.startsWith("VIDEO")) "VIDEO" else kind))
        val type = if (kind == "VIDEO") "anime" else "manga"
        return when (session.service) {
            1 -> request("https://shikimori.io/api/v2/user_rates", params = mapOf("user_id" to session.userId,
                "target_id" to "$id", "target_type" to if (kind == "VIDEO") "Anime" else "Manga"), session = session)
                .jsonArray.firstOrNull()?.jsonObject?.let { parseEntry(1, id, it, kind) }
            2 -> graphql("query { MediaList(userId: ${session.userId}, mediaId: $id) { id status progress score(format: POINT_10) notes } }",
                session, allowMissing = true)["MediaList"]?.takeIf { it is JsonObject }?.jsonObject?.let { parseEntry(2, id, it, kind) }
            3 -> request("https://api.myanimelist.net/v2/$type/$id", params = mapOf("fields" to "my_list_status"), session = session)
                .jsonObject["my_list_status"]?.takeIf { it is JsonObject }?.jsonObject?.let { parseEntry(3, id, it, kind) }
            4 -> request("https://kitsu.app/api/edge/library-entries", params = mapOf("filter[userId]" to session.userId,
                "filter[${type}Id]" to "$id"), session = session).jsonObject.arr("data").firstOrNull()?.jsonObject
                ?.let { parseEntry(4, id, it, kind) }
            5 -> bangumiEntry(session, id, kind)
            // MU and SIMKL expose the user's list rather than a single entry endpoint.
            6 -> mangaUpdatesEntry(session, id)
            7 -> simklEntry(session, id, kind)
            8 -> mangaBaka.entry(session, id)
            11 -> comick.entry(session, id, kind)
            TMDB -> tmdbEntry(session, id)
            else -> error("Unsupported account")
        }
    }

    data class AniListProgressSnapshot(
        val entryId: Int,
        val progress: Int,
        val revision: Int,
        val completedSeriesEpisodes: Int? = null,
    )

    /** Unlike the generic catalog view, malformed progress is never normalized to zero. */
    suspend fun readAniListProgress(
        session: TrackingSession,
        mediaId: Int,
        verifyEpisodes: Boolean = false,
    ): AniListProgressSnapshot? {
        val userId = aniListProgressUser(session, mediaId)
        val media = if (verifyEpisodes) " Media(id: $mediaId, type: ANIME) { id type format status episodes }" else ""
        val response = graphql(
            "query { Viewer { id } MediaList(userId: $userId, mediaId: $mediaId) { id userId mediaId progress updatedAt }$media }",
            session, allowMissing = true,
        )
        if ((response["Viewer"] as? JsonObject)?.integer("id") != userId) return null
        val row = response["MediaList"] as? JsonObject ?: return null
        val snapshot = row.aniListProgressSnapshot(userId, mediaId) ?: return null
        if (!verifyEpisodes) return snapshot
        val series = response["Media"] as? JsonObject ?: return null
        fun mediaText(key: String) = (series[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (series.integer("id") != mediaId || mediaText("type") != "ANIME" ||
            mediaText("format") !in setOf("TV", "TV_SHORT") || mediaText("status") != "FINISHED"
        ) return null
        val count = series.integer("episodes")?.takeIf { it in 2..100_000 && snapshot.progress <= it } ?: return null
        return snapshot.copy(completedSeriesEpisodes = count)
    }

    /** Reader-generated reports can only advance the existing list entry for this account. */
    suspend fun reportAniListProgress(
        session: TrackingSession,
        mediaId: Int,
        entryId: Int,
        progress: Int,
        stillCurrent: suspend () -> Boolean,
    ): Boolean {
        if (entryId <= 0 || progress !in 1..100_000 || !stillCurrent()) return false
        val expected = readAniListProgress(session, mediaId) ?: return false
        if (expected.entryId != entryId || progress <= expected.progress) return false
        return advanceAniListProgress(session, mediaId, expected, progress, stillCurrent)
    }

    /**
     * A progress-only view for the reconciliation engine. MAL has no distinct list-row ID:
     * the account and media type/ID address a row, and updated_at detects changes before writing.
     */
    data class TrackerProgressSnapshot(
        val entryId: Int,
        val progress: Int,
        val revision: String,
        val completedSeriesEpisodes: Int? = null,
        val uploadLimit: Int = 100_000,
        val catalogEpisodeIds: List<Int> = emptyList(),
    ) {
        fun canAdvanceTo(target: Int): Boolean = target > progress && target <= uploadLimit &&
            completedSeriesEpisodes?.let { target <= it } != false
    }

    suspend fun readTrackerProgress(session: TrackingSession, mediaId: Int, kind: String): TrackerProgressSnapshot? =
        when (session.service) {
            PublicTrackingSite.ANILIST.id -> readAniListProgress(session, mediaId, kind == "VIDEO")?.let {
                TrackerProgressSnapshot(it.entryId, it.progress, it.revision.toString(), it.completedSeriesEpisodes)
            }
            PublicTrackingSite.MAL.id -> readMalProgress(session, mediaId, kind)
            PublicTrackingSite.KITSU.id, PublicTrackingSite.SHIKIMORI.id -> readCatalogTrackerProgress(session, mediaId, kind)
            PublicTrackingSite.BANGUMI.id -> if (kind == "VIDEO") readBangumiEpisodeProgress(session, mediaId) else null
            else -> null
        }

    suspend fun advanceTrackerProgress(
        session: TrackingSession,
        mediaId: Int,
        kind: String,
        expected: TrackerProgressSnapshot,
        progress: Int,
        stillCurrent: suspend () -> Boolean,
    ): Boolean {
        if (!expected.canAdvanceTo(progress)) return false
        return when (session.service) {
            PublicTrackingSite.ANILIST.id -> advanceAniListProgress(
                session, mediaId,
                AniListProgressSnapshot(expected.entryId, expected.progress,
                    expected.revision.toIntOrNull() ?: return false, expected.completedSeriesEpisodes),
                progress, stillCurrent,
            )
            PublicTrackingSite.MAL.id -> {
                val wire = malProgressWire(kind) ?: return false
                if (expected.entryId != mediaId || expected.completedSeriesEpisodes?.let { progress > it } == true ||
                    readMalProgress(session, mediaId, kind) != expected || !stillCurrent()
                ) return false
                // MAL documents this as an upsert; the final reread is not a server CAS.
                putMalProgress(session, mediaId, wire, progress)
            }
            PublicTrackingSite.BANGUMI.id -> {
                if (kind != "VIDEO" || expected.entryId != mediaId ||
                    expected.catalogEpisodeIds.size != expected.completedSeriesEpisodes ||
                    readBangumiEpisodeProgress(session, mediaId) != expected || !stillCurrent()
                ) return false
                val episodeIds = expected.catalogEpisodeIds.subList(expected.progress, progress)
                request("https://api.bgm.tv/v0/users/-/collections/$mediaId/episodes", "PATCH",
                    session = session, redact = true, body = buildJsonObject {
                        putJsonArray("episode_id") { episodeIds.forEach { add(it) } }
                        put("type", 2)
                    })
                val confirmed = readBangumiEpisodeProgress(session, mediaId)
                confirmed?.catalogEpisodeIds == expected.catalogEpisodeIds && confirmed?.progress == progress
            }
            PublicTrackingSite.KITSU.id, PublicTrackingSite.SHIKIMORI.id -> {
                if (readCatalogTrackerProgress(session, mediaId, kind) != expected || !stillCurrent()) return false
                writeCatalogTrackerProgress(session, mediaId, kind, expected.entryId, progress)
            }
            else -> false
        }
    }

    /**
     * Bangumi stores episode states independently; ep_status is not proof of a watched prefix.
     * Only normal, already-aired TV episodes with an exact 1-based sequence are mapped.
     */
    private suspend fun readBangumiEpisodeProgress(session: TrackingSession, mediaId: Int): TrackerProgressSnapshot? {
        val account = session.userId.toIntOrNull()?.takeIf { it > 0 } ?: return null
        if (mediaId <= 0 || session.accessToken.isBlank()) return null
        val viewer = request("https://api.bgm.tv/v0/me", session = session, redact = true) as? JsonObject ?: return null
        if (viewer.integer("id") != account) return null
        val username = viewer.str("username")?.takeIf { it.length in 1..128 && it !in setOf(".", "..", "-") } ?: return null
        val collectionUrl = URLBuilder("https://api.bgm.tv/v0/users").apply {
            appendPathSegments(username, "collections", mediaId.toString(), encodeSlash = true)
        }.buildString()
        val collection = request(collectionUrl, session = session, missing = true, redact = true) as? JsonObject ?: return null
        if (collection.integer("subject_id") != mediaId || collection.integer("subject_type") != 2) return null
        val status = collection.integer("type")?.takeIf { it in 1..5 } ?: return null
        val revision = collection.str("updated_at") ?: return null
        val subject = request("https://api.bgm.tv/v0/subjects/$mediaId", missing = true, redact = true)
            as? JsonObject ?: return null
        if (subject.integer("id") != mediaId || subject.integer("type") != 2 || subject.str("platform") != "TV") return null
        val total = subject.integer("eps")?.takeIf { it in 2..1000 } ?: return null
        val page = request("https://api.bgm.tv/v0/users/-/collections/$mediaId/episodes",
            params = mapOf("episode_type" to "0", "limit" to "1000", "offset" to "0"),
            session = session, missing = true, redact = true) as? JsonObject ?: return null
        val data = page["data"] as? JsonArray ?: return null
        if (page.integer("offset") != 0 || page.integer("total") != total || data.size != total) return null
        val today = kotlin.time.Clock.System.now().toString().take(10)
        val episodes = data.map { value ->
            val row = value as? JsonObject ?: return null
            val episode = row.obj("episode")
            val id = episode.integer("id")?.takeIf { it > 0 } ?: return null
            val number = episode.integer("sort")?.takeIf { it in 1..total } ?: return null
            val episodeNumber = episode["ep"]
            if (episode.integer("type") != 0 || (episodeNumber != null && episodeNumber != JsonNull &&
                episode.integer("ep") != number)) return null
            val date = episode.str("airdate")?.takeIf { TrackingDates.isDate(it) && it < today } ?: return null
            val state = row.integer("type")?.takeIf { it in 0..3 } ?: return null
            val updatedAt = row.number("updated_at")?.takeIf { it >= 0 } ?: return null
            BangumiProgressEpisode(id, number, state, date, updatedAt)
        }.sortedBy { it.number }
        if (episodes.withIndex().any { (index, episode) -> episode.number != index + 1 } ||
            episodes.map { it.id }.distinct().size != total) return null
        val watched = episodes.takeWhile { it.state == 2 }.size
        val tail = episodes.drop(watched)
        // Never fill a hole over viewed or dropped entries, or turn the work into "completed".
        val cap = if (status == 3 && tail.none { it.state == 2 }) {
            minOf(total - 1, watched + tail.takeWhile { it.state in 0..1 }.size)
        } else 0
        val episodeRevision = episodes.joinToString(";") { "${it.id}:${it.number}:${it.state}:${it.airdate}:${it.updatedAt}" }
        return TrackerProgressSnapshot(mediaId, watched, "$revision:$status:$episodeRevision",
            completedSeriesEpisodes = total, uploadLimit = cap, catalogEpisodeIds = episodes.map { it.id })
    }

    private data class BangumiProgressEpisode(
        val id: Int, val number: Int, val state: Int, val airdate: String, val updatedAt: Long,
    )

    /** Keep legacy progress reporting forward-only without limiting it to released catalog entries. */
    suspend fun reportCatalogTrackerChapter(
        session: TrackingSession, mediaId: Int, entryId: Int, video: Boolean, progress: Int,
        stillCurrent: suspend () -> Boolean,
    ): Boolean {
        if (session.service !in setOf(PublicTrackingSite.KITSU.id, PublicTrackingSite.SHIKIMORI.id) ||
            entryId <= 0 || progress !in 1..100_000 || !stillCurrent()
        ) return false
        val kind = if (video) "VIDEO" else "MANGA"
        val expected = readCatalogTrackerProgress(session, mediaId, kind, verifyMedia = false) ?: return false
        if (entryId != expected.entryId || !expected.canAdvanceTo(progress) ||
            readCatalogTrackerProgress(session, mediaId, kind, verifyMedia = false) != expected || !stillCurrent()
        ) return false
        return writeCatalogTrackerProgress(session, mediaId, kind, entryId, progress, requireActiveStatus = false)
    }

    private suspend fun readCatalogTrackerProgress(
        session: TrackingSession, mediaId: Int, kind: String, verifyMedia: Boolean = true,
    ): TrackerProgressSnapshot? {
        val account = session.userId.toIntOrNull()?.takeIf { it > 0 } ?: return null
        if (mediaId <= 0 || session.accessToken.isBlank() || !supportsTrackerProgress(session.service, kind)) return null
        val anime = kind == "VIDEO"
        val kitsu = session.service == PublicTrackingSite.KITSU.id
        val mediaType = if (anime) "anime" else "manga"
        val field = if (kitsu) "progress" else if (anime) "episodes" else "chapters"
        val viewer = if (kitsu) {
            val users = request("https://kitsu.app/api/edge/users", params = mapOf("filter[self]" to "true"),
                session = session, redact = true) as? JsonObject ?: return null
            val user = (users["data"] as? JsonArray)?.singleOrNull() as? JsonObject ?: return null
            user.takeIf { it.str("type") == "users" }
        } else request("https://shikimori.io/api/users/whoami", session = session, redact = true) as? JsonObject
        if (viewer?.integer("id") != account) return null
        val row = if (kitsu) {
            val rates = request("https://kitsu.app/api/edge/library-entries", params = mapOf(
                "filter[userId]" to account.toString(), "filter[${mediaType}Id]" to mediaId.toString(),
                "include" to "user,media",
            ), session = session, redact = true) as? JsonObject ?: return null
            if (rates.obj("links").str("next") != null) return null
            (rates["data"] as? JsonArray)?.singleOrNull() as? JsonObject
        } else {
            val rates = request("https://shikimori.io/api/v2/user_rates", params = mapOf(
                "user_id" to account.toString(), "target_id" to mediaId.toString(),
                "target_type" to if (anime) "Anime" else "Manga",
            ), session = session, redact = true)
            (rates as? JsonArray)?.singleOrNull() as? JsonObject
        } ?: return null
        val entryId = row.ownedCatalogEntryId(session, mediaId, anime) ?: return null
        val attrs = if (kitsu) row.obj("attributes") else row
        val progress = attrs.integer(field)?.takeIf { it in 0..(if (kitsu) 100_000 else 9999) } ?: return null
        val revision = attrs.str(if (kitsu) "updatedAt" else "updated_at") ?: return null
        val status = attrs.str("status") ?: return null
        if (!verifyMedia) return TrackerProgressSnapshot(
            entryId, progress, "$revision|$status", uploadLimit = if (kitsu) 100_000 else 9999,
        )
        val media = if (kitsu) {
            val payload = request("https://kitsu.app/api/edge/$mediaType/$mediaId", missing = true, redact = true)
                as? JsonObject ?: return null
            val data = payload.obj("data")
            if (data.integer("id") != mediaId || data.str("type") != mediaType) return null
            data.obj("attributes")
        } else {
            val path = if (anime) "animes" else if (kind == "NOVEL") "ranobe" else "mangas"
            val data = request("https://shikimori.io/api/$path/$mediaId", missing = true, redact = true)
                as? JsonObject ?: return null
            if (data.integer("id") != mediaId) return null
            data
        }
        val format = media.str(if (kitsu) "subtype" else "kind")?.lowercase()
        if (anime && (format != "tv" || media.str("status") != (if (kitsu) "finished" else "released"))) return null
        if (kind == "NOVEL" && (if (kitsu) format != "novel" else format !in setOf("light_novel", "novel"))) return null
        if (kind == "MANGA" && format !in setOf("manga", "manhwa", "manhua", "one_shot", "oneshot", "doujin", "doujinshi", "oel")) return null
        val total = media.integer(if (kitsu) if (anime) "episodeCount" else "chapterCount" else field)
            ?.takeIf { it in 1..100_000 }
        if ((anime && (total == null || total < 2)) || total?.let { progress > it } == true) return null
        // Both sites can implicitly change status at completion, and Shikimori can fill volume counts.
        // Kitsu can also move non-current entries to current. Allow pulls; never propose these writes.
        val active = if (kitsu) status == "current" else status == "watching" && progress > 0
        val writeCap = if (active && total != null) minOf(total - 1, if (kitsu) 100_000 else 9999) else 0
        return TrackerProgressSnapshot(entryId, progress, revision, if (anime) total else null, writeCap)
    }

    private fun JsonObject.ownedCatalogEntryId(session: TrackingSession, mediaId: Int, anime: Boolean): Int? {
        val owner = session.userId.toIntOrNull()
        val matches = if (session.service == PublicTrackingSite.KITSU.id) {
            val relations = obj("relationships")
            val user = relations.obj("user").obj("data")
            val media = relations.obj("media").obj("data")
            str("type") == "libraryEntries" && user.str("type") == "users" && user.integer("id") == owner &&
                media.str("type") == (if (anime) "anime" else "manga") && media.integer("id") == mediaId
        } else {
            integer("user_id") == owner && integer("target_id") == mediaId &&
                str("target_type") == if (anime) "Anime" else "Manga"
        }
        return integer("id")?.takeIf { matches && it > 0 }
    }

    private suspend fun writeCatalogTrackerProgress(
        session: TrackingSession, mediaId: Int, kind: String, entryId: Int, progress: Int,
        requireActiveStatus: Boolean = true,
    ): Boolean {
        val anime = kind == "VIDEO"
        val kitsu = session.service == PublicTrackingSite.KITSU.id
        val field = if (anime) "episodes" else "chapters"
        val result = if (kitsu) {
            val response = request("https://kitsu.app/api/edge/library-entries/$entryId", "PATCH",
                params = mapOf("include" to "user,media"), session = session, redact = true, body = buildJsonObject {
                    putJsonObject("data") {
                        put("id", entryId.toString())
                        put("type", "libraryEntries")
                        putJsonObject("attributes") { put("progress", progress) }
                    }
                }) as? JsonObject ?: return false
            response.obj("data")
        } else request("https://shikimori.io/api/v2/user_rates/$entryId", "PATCH", session = session, redact = true,
            body = buildJsonObject { putJsonObject("user_rate") { put(field, progress) } }) as? JsonObject ?: return false
        if (result.ownedCatalogEntryId(session, mediaId, anime) != entryId) return false
        return if (kitsu) result.obj("attributes").integer("progress") == progress &&
            (!requireActiveStatus || result.obj("attributes").str("status") == "current")
        else result.integer(field) == progress && (!requireActiveStatus || result.str("status") == "watching")
    }

    /** Protect an existing, enabled legacy MAL scrobble without changing its chapter-number policy. */
    suspend fun reportMalReaderProgress(
        session: TrackingSession, mediaId: Int, video: Boolean, progress: Int,
        stillCurrent: suspend () -> Boolean,
    ): Boolean {
        if (session.service != PublicTrackingSite.MAL.id || progress !in 1..100_000 || !stillCurrent()) return false
        val kind = if (video) "VIDEO" else "MANGA"
        val expected = readMalProgress(session, mediaId, kind, verifyMedia = false) ?: return false
        if (progress <= expected.progress || readMalProgress(session, mediaId, kind, verifyMedia = false) != expected ||
            !stillCurrent()
        ) return false
        return putMalProgress(session, mediaId, requireNotNull(malProgressWire(kind)), progress)
    }

    private suspend fun putMalProgress(session: TrackingSession, mediaId: Int, wire: MalProgressWire, progress: Int): Boolean {
        // The official sample and existing Android/iOS adapter use PUT with a single progress field.
        val result = request(
            "https://api.myanimelist.net/v2/${wire.path}/$mediaId/my_list_status", "PUT",
            session = session, form = mapOf(wire.writeField to progress.toString()), redact = true,
        ) as? JsonObject ?: return false
        return result.integer(wire.field) == progress
    }

    private data class MalProgressWire(val path: String, val field: String, val writeField: String = field)

    private fun malProgressWire(kind: String): MalProgressWire? = when (kind) {
        "MANGA", "NOVEL" -> MalProgressWire("manga", "num_chapters_read")
        "VIDEO" -> MalProgressWire("anime", "num_episodes_watched", "num_watched_episodes")
        else -> null
    }

    private suspend fun readMalProgress(
        session: TrackingSession, mediaId: Int, kind: String, verifyMedia: Boolean = true,
    ): TrackerProgressSnapshot? {
        val account = session.userId.toIntOrNull()?.takeIf { it > 0 } ?: return null
        if (mediaId <= 0 || session.accessToken.isBlank()) return null
        val wire = malProgressWire(kind) ?: return null
        val viewer = request("https://api.myanimelist.net/v2/users/@me", session = session, redact = true) as? JsonObject
        if (viewer?.integer("id") != account) return null
        val fields = when {
            !verifyMedia -> "id,my_list_status"
            kind == "VIDEO" -> "id,my_list_status,media_type,status,num_episodes"
            else -> "id,my_list_status,media_type"
        }
        val media = request("https://api.myanimelist.net/v2/${wire.path}/$mediaId", params = mapOf("fields" to fields),
            session = session, missing = true, redact = true) as? JsonObject ?: return null
        if (media.integer("id") != mediaId) return null
        val type = media.str("media_type")
        if (verifyMedia) when (kind) {
            "MANGA" -> if (type !in setOf("manga", "one_shot", "doujinshi", "manhwa", "manhua", "oel")) return null
            "NOVEL" -> if (type !in setOf("novel", "light_novel")) return null
            "VIDEO" -> if (type != "tv" || media.str("status") != "finished_airing") return null
        }
        val list = media["my_list_status"] as? JsonObject ?: return null
        if (list.str("status").isNullOrBlank()) return null
        val progress = list.integer(wire.field)?.takeIf { it in 0..100_000 } ?: return null
        val revision = list.str("updated_at")?.takeIf { it.isNotBlank() } ?: return null
        val total = if (verifyMedia && kind == "VIDEO")
            media.integer("num_episodes")?.takeIf { it in 2..100_000 && progress <= it } ?: return null
        else null
        return TrackerProgressSnapshot(mediaId, progress, revision, total)
    }

    /** Best-effort check, not a server CAS. Address the existing entry by ID and only write progress. */
    suspend fun advanceAniListProgress(
        session: TrackingSession,
        mediaId: Int,
        expected: AniListProgressSnapshot,
        progress: Int,
        stillCurrent: suspend () -> Boolean,
    ): Boolean {
        val userId = aniListProgressUser(session, mediaId)
        require(progress > expected.progress && progress <= 100_000)
        if (expected.completedSeriesEpisodes?.let { progress > it } == true ||
            readAniListProgress(session, mediaId, expected.completedSeriesEpisodes != null) != expected ||
            !stillCurrent()
        ) return false
        val entryId = expected.entryId
        val result = graphql(
            "mutation { SaveMediaListEntry(id: $entryId, progress: $progress) { id userId mediaId progress updatedAt } }",
            session,
        )["SaveMediaListEntry"] as? JsonObject ?: return false
        val updated = result.aniListProgressSnapshot(userId, mediaId) ?: return false
        return updated.entryId == expected.entryId && updated.progress == progress
    }

    private fun aniListProgressUser(session: TrackingSession, mediaId: Int): Int {
        require(session.service == PublicTrackingSite.ANILIST.id && session.accessToken.isNotBlank() && mediaId > 0)
        return requireNotNull(session.userId.toIntOrNull()?.takeIf { it > 0 })
    }

    private fun JsonObject.aniListProgressSnapshot(userId: Int, mediaId: Int): AniListProgressSnapshot? {
        if (integer("userId") != userId || integer("mediaId") != mediaId) return null
        val id = integer("id")?.takeIf { it > 0 } ?: return null
        val progress = integer("progress")?.takeIf { it in 0..100_000 } ?: return null
        val revision = integer("updatedAt")?.takeIf { it >= 0 } ?: return null
        return AniListProgressSnapshot(id, progress, revision)
    }

    /** Lists stay remote until the user selects a local work; fetching does not import or overwrite library records. */
    suspend fun collection(session: TrackingSession, kind: String, status: String, page: Int): List<TrackingCollectionItem> {
        require(page > 0 && site(session).supports(if (kind.startsWith("VIDEO")) "VIDEO" else kind))
        if (session.service == TMDB) return tmdbCollection(session, kind, status, page)
        if (session.service == 8) return mangaBaka.collection(session, kind, status, page).items
        if (session.service == 11) return comick.collection(session, kind, status, page).items
        val wire = status(session.service, status, kind)
        val type = if (kind == "VIDEO") "anime" else "manga"
        val offset = (page - 1) * 20
        fun mapped(media: JsonObject, rate: JsonObject, mediaKind: String = kind): TrackingCollectionItem {
            val item = catalog.catalogItem(site(session), media, mediaKind)
            return TrackingCollectionItem(item, parseEntry(session.service, item.remoteId, rate, mediaKind))
        }
        return when (session.service) {
            1 -> request("https://shikimori.io/api/users/${session.userId}/${type}_rates", params = mapOf(
                "page" to "$page", "limit" to "20", "status" to wire), session = session).jsonArray
                .map { it.jsonObject }.map { mapped(it.obj(type), it) }
            2 -> graphql("""query { Page(page: $page, perPage: 20) { mediaList(userId: ${session.userId},
                type: ${if (kind == "VIDEO") "ANIME" else "MANGA"}, status: $wire, sort: UPDATED_TIME_DESC) {
                id status progress score(format: POINT_10) notes
                media { id type format title { userPreferred native english romaji } coverImage { large } siteUrl } } } }""", session)
                .obj("Page").arr("mediaList").map { it.jsonObject }.map { mapped(it.obj("media"), it) }
            3 -> request("https://api.myanimelist.net/v2/users/@me/${type}list", params = mapOf("limit" to "20", "offset" to "$offset",
                "status" to wire, "fields" to "list_status,media_type,alternative_titles"), session = session).jsonObject.arr("data")
                .map { it.jsonObject }.map { mapped(it.obj("node"), it.obj("list_status")) }
            4 -> {
                val data = request("https://kitsu.app/api/edge/library-entries", params = mapOf("filter[userId]" to session.userId,
                    "filter[kind]" to type, "filter[status]" to wire, "include" to type, "page[limit]" to "20",
                    "page[offset]" to "$offset"), session = session).jsonObject
                val included = data.arr("included").map { it.jsonObject }.associateBy { it.str("id") }
                data.arr("data").mapNotNull { raw ->
                    val rate = raw.jsonObject
                    val mediaId = rate.obj("relationships").obj(type).obj("data").str("id")
                    included[mediaId]?.let { mapped(it, rate) }
                }
            }
            5 -> bangumiCollection(session, wire, kind, offset).map { mapped(it.obj("subject"), it) }
            6 -> request("https://api.mangaupdates.com/v1/lists/$wire/search", "POST", session = session,
                body = buildJsonObject { put("page", page); put("perpage", 20) }).jsonObject.arr("results")
                .map { it.jsonObject.obj("record") }.map { record ->
                    val series = record.obj("series")
                    val id = series.number("id") ?: 0
                    val metadata = TrackingMetadata(6, id, series.str("title").orEmpty(),
                        url = series.str("url").orEmpty(), mediaKind = kind)
                    TrackingCollectionItem(metadata, TrackingEntry(id, status = status, progress = record.obj("status").integer("chapter") ?: 0))
                }
            7 -> {
                val scope = simklScope(kind)
                val data = request("https://api.simkl.com/sync/all-items/$scope/$wire", session = session).jsonObject
                data.arr(scope).drop(offset).take(20).map { it.jsonObject }.map { rate ->
                    val raw = rate.obj(if (scope == "movies") "movie" else "show")
                    val item = catalog.catalogItem(site(session), raw, "VIDEO").copy(remoteType = simklDomain(kind),
                        url = "https://simkl.com/${simklDomain(kind)}/${raw.obj("ids").number("simkl")}")
                    TrackingCollectionItem(item, TrackingEntry(item.remoteId, status = status,
                        progress = if (scope == "movies") { if (status == "COMPLETED") 1 else 0 }
                            else rate.integer("watched_episodes_count") ?: 0, score = rate.decimal("user_rating") ?: 0f))
                }
            }
            else -> error("Unsupported account")
        }.filter { it.item.remoteId > 0 && it.item.title.isNotBlank() }
    }

    suspend fun update(session: TrackingSession, kind: String, value: TrackingEntry, existing: Boolean): TrackingEntry {
        require(value.remoteId > 0 && value.progress in 0..100_000 && value.score.isFinite() && value.score in 0f..10f)
        require(site(session).supports(if (kind.startsWith("VIDEO")) "VIDEO" else kind))
        if (session.service == 7 && kind == "VIDEO_MOVIE") require(value.progress <= 1)
        if (session.service == 11) {
            // Legacy integer callers cannot express decimal, nonnumeric, or missing progress. Preserve the
            // complete remote progress (and rating) unless the dedicated explicit-edit API is used.
            return requireNotNull(comick.edit(session, value.remoteId, status = value.status, existing = existing))
        }
        if (session.service == TMDB) return tmdbUpdate(session, value)
        if (session.service == 8) return if (existing) requireNotNull(mangaBaka.edit(session, value.remoteId,
            value.status, value.score, value.note, value.progress)) else mangaBaka.create(session, value)
        val status = status(session.service, value.status, kind)
        val id = value.remoteId
        val type = if (kind == "VIDEO") "anime" else "manga"
        when (session.service) {
            1 -> {
                val rate = buildJsonObject {
                    put("target_id", id); put("target_type", if (kind == "VIDEO") "Anime" else "Manga")
                    put("user_id", session.userId.toLong()); put("status", status); put("score", value.score.roundToInt())
                    put(if (kind == "VIDEO") "episodes" else "chapters", value.progress); put("text", value.note)
                }
                val result = request("https://shikimori.io/api/v2/user_rates${if (existing) "/${value.entryId}" else ""}",
                    if (existing) "PATCH" else "POST", session = session, body = buildJsonObject { put("user_rate", rate) })
                return parseEntry(1, id, result.jsonObject, kind)
            }
            2 -> {
                val result = graphql("""mutation { SaveMediaListEntry(mediaId: $id, status: $status,
                    progress: ${value.progress}, scoreRaw: ${(value.score * 10).roundToInt()}, notes: ${JsonPrimitive(value.note)}) {
                    id status progress score(format: POINT_10) notes } }""", session)
                return parseEntry(2, id, result.obj("SaveMediaListEntry"), kind)
            }
            3 -> {
                val fields = mapOf("status" to status, "score" to "${value.score.roundToInt()}",
                    (if (kind == "VIDEO") "num_watched_episodes" else "num_chapters_read") to "${value.progress}", "comments" to value.note)
                request("https://api.myanimelist.net/v2/$type/$id/my_list_status", "PUT", session = session, form = fields)
            }
            4 -> {
                val data = buildJsonObject {
                    put("type", "libraryEntries")
                    if (existing) put("id", value.entryId.toString())
                    put("attributes", buildJsonObject {
                        put("status", status); put("progress", value.progress); put("notes", value.note)
                        put("ratingTwenty", if (value.score == 0f) JsonNull else JsonPrimitive((value.score * 2).roundToInt().coerceIn(2, 20)))
                    })
                    if (!existing) put("relationships", buildJsonObject {
                        put(type, buildJsonObject { put("data", buildJsonObject { put("type", type); put("id", "$id") }) })
                        put("user", buildJsonObject { put("data", buildJsonObject { put("type", "users"); put("id", session.userId) }) })
                    })
                }
                val result = request("https://kitsu.app/api/edge/library-entries${if (existing) "/${value.entryId}" else ""}",
                    if (existing) "PATCH" else "POST", session = session, body = buildJsonObject { put("data", data) })
                return parseEntry(4, id, result.jsonObject.obj("data"), kind)
            }
            5 -> {
                val isVideo = kind.startsWith("VIDEO")
                request("https://api.bgm.tv/v0/users/-/collections/$id", "POST",
                    session = session, body = buildJsonObject {
                        put("type", status.toInt())
                        if (!isVideo && (existing || value.progress > 0)) put("ep_status", value.progress)
                        if (existing || value.score > 0f) put("rate", value.score.roundToInt())
                        if (existing || value.note.isNotEmpty()) put("comment", value.note)
                    })
                if (isVideo && (existing || value.progress > 0)) {
                    bangumiUpdateEpisodes(session, id, value.progress, clearAfter = existing)
                }
            }
            6 -> {
                val item = buildJsonArray { add(buildJsonObject {
                    put("series", buildJsonObject { put("id", id) }); put("list_id", status.toInt())
                    put("status", buildJsonObject { put("chapter", value.progress) })
                }) }
                request("https://api.mangaupdates.com/v1/lists/series${if (existing) "/update" else ""}", "POST", session = session, body = item)
                request("https://api.mangaupdates.com/v1/series/$id/rating", if (value.score == 0f) "DELETE" else "PUT",
                    session = session, body = if (value.score == 0f) null else buildJsonObject { put("rating", value.score.roundToInt()) },
                    missing = value.score == 0f)
            }
            7 -> {
                val container = if (kind == "VIDEO_MOVIE") "movies" else "shows"
                request("https://api.simkl.com/sync/add-to-list", "POST", session = session, body = buildJsonObject {
                    put(container, buildJsonArray { add(buildJsonObject {
                        put("to", status); put("ids", buildJsonObject { put("simkl", id) })
                    }) })
                })
                if (value.progress > 0) request("https://api.simkl.com/sync/history", "POST", session = session, body = buildJsonObject {
                    put(container, buildJsonArray { add(buildJsonObject {
                        put("ids", buildJsonObject { put("simkl", id) })
                        if (kind != "VIDEO_MOVIE") put("episodes", buildJsonArray { for (episode in 1..value.progress) add(buildJsonObject { put("number", episode) }) })
                    }) })
                })
                request("https://api.simkl.com/sync/ratings${if (value.score == 0f) "/remove" else ""}", "POST", session = session,
                    body = buildJsonObject { put(container, buildJsonArray { add(buildJsonObject {
                        put("ids", buildJsonObject { put("simkl", id) }); if (value.score > 0) put("rating", value.score.roundToInt())
                    }) }) }, missing = value.score == 0f)
            }
        }
        return value
    }

    /** Automatic updates intentionally carry only progress. They must not rewrite user-edited remote fields. */
    suspend fun advance(session: TrackingSession, kind: String, entry: TrackingEntry, progress: Int): TrackingEntry {
        require(progress > entry.progress && progress <= 100_000)
        // TMDB keeps no watch progress; there is nothing to send.
        if (session.service == TMDB) return entry
        if (session.service == 8) {
            mangaBaka.advance(session, entry.remoteId, progress)
            return requireNotNull(mangaBaka.entry(session, entry.remoteId))
        }
        val id = entry.remoteId
        val anime = kind == "VIDEO"
        when (session.service) {
            1 -> request("https://shikimori.io/api/v2/user_rates/${entry.entryId}", "PATCH", session = session,
                body = buildJsonObject { put("user_rate", buildJsonObject { put(if (anime) "episodes" else "chapters", progress) }) })
            2 -> graphql("mutation { SaveMediaListEntry(mediaId: $id, progress: $progress) { id } }", session)
            3 -> request("https://api.myanimelist.net/v2/${if (anime) "anime" else "manga"}/$id/my_list_status", "PUT",
                session = session, form = mapOf((if (anime) "num_watched_episodes" else "num_chapters_read") to "$progress"))
            4 -> request("https://kitsu.app/api/edge/library-entries/${entry.entryId}", "PATCH", session = session,
                body = buildJsonObject { put("data", buildJsonObject {
                    put("id", entry.entryId.toString()); put("type", "libraryEntries")
                    put("attributes", buildJsonObject { put("progress", progress) })
                }) })
            5 -> if (kind.startsWith("VIDEO")) {
                bangumiUpdateEpisodes(session, id, progress, clearAfter = false)
            } else {
                request("https://api.bgm.tv/v0/users/-/collections/$id", "PATCH", session = session,
                    body = buildJsonObject { put("ep_status", progress) })
            }
            6 -> request("https://api.mangaupdates.com/v1/lists/series/update", "POST", session = session,
                body = buildJsonArray { add(buildJsonObject {
                    put("series", buildJsonObject { put("id", id) })
                    put("list_id", entry.remoteStatus?.toLongOrNull() ?: status(6, entry.status, kind).toLong())
                    put("status", buildJsonObject { put("chapter", progress) })
                }) })
            7 -> request("https://api.simkl.com/sync/history", "POST", session = session, body = buildJsonObject {
                put(if (kind == "VIDEO_MOVIE") "movies" else "shows", buildJsonArray { add(buildJsonObject {
                    put("ids", buildJsonObject { put("simkl", id) })
                    if (kind != "VIDEO_MOVIE") put("episodes", buildJsonArray { for (episode in entry.progress + 1..progress) add(buildJsonObject { put("number", episode) }) })
                }) })
            })
        }
        return entry.copy(progress = progress)
    }

    /** Sites and media kinds whose connected account can produce recommendations from its own list. */
    fun supportsPersonalizedRecommendations(service: Int, mediaKind: String): Boolean = when (service) {
        2 -> mediaKind in listOf("VIDEO", "MANGA", "NOVEL")
        3, TMDB -> mediaKind == "VIDEO"
        else -> false
    }

    /**
     * Recommendations derived from the account's own list. Works already on the list are left out where the site
     * says so (AniList, TMDB; MAL's suggestions already skip them). TMDB builds one page from up to four seeds.
     */
    suspend fun personalizedRecommendations(session: TrackingSession, mediaKind: String, page: Int = 1): TrackingPage {
        require(page > 0)
        require(supportsPersonalizedRecommendations(session.service, mediaKind)) { "此网站不支持该作品类型的推荐" }
        val result = when (session.service) {
            3 -> {
                val data = request("https://api.myanimelist.net/v2/anime/suggestions", params = mapOf("limit" to "20",
                    "offset" to "${(page - 1) * 20}", "fields" to MAL_SUGGESTION_FIELDS), session = session).jsonObject
                TrackingPage(data.arr("data").map { catalog.catalogItem(PublicTrackingSite.MAL, it.jsonObject.obj("node"), "VIDEO") },
                    hasMore = data.obj("paging")["next"].let { it != null && it !is JsonNull })
            }
            2 -> {
                val data = graphql("""query { Page(page: $page, perPage: 25) { pageInfo { hasNextPage }
                    recommendations(onList: true, sort: RATING_DESC) { mediaRecommendation { id type format
                    title { userPreferred native english romaji } coverImage { large } averageScore meanScore genres startDate { year }
                    episodes chapters siteUrl mediaListEntry { id } } } } }""", session).obj("Page")
                val items = data.arr("recommendations").mapNotNull { it.jsonObject["mediaRecommendation"] as? JsonObject }
                    .filter { it["mediaListEntry"].let { entry -> entry == null || entry is JsonNull } }
                    .map { catalog.catalogItem(PublicTrackingSite.ANILIST, it, mediaKind) }
                    .filter { it.mediaKind == mediaKind }
                TrackingPage(items, data.obj("pageInfo")["hasNextPage"]?.jsonPrimitive?.booleanOrNull == true)
            }
            else -> if (page > 1) TrackingPage(emptyList(), false) else tmdbRecommendations(session)
        }
        return result.copy(items = result.items.filter { it.remoteId > 0 && it.title.isNotBlank() }.distinctBy { it.remoteId })
    }

    /** Whether the tracking site's authenticated API supports publishing comments, impressions, or replies. */
    fun supportsCommunityPosting(service: Int): Boolean = service in listOf(1, 2, 4, 5)

    /**
     * Publishes a comment / reading impression on a specific work on the tracking site (or a general text post when
     * [remoteId] is null on AniList).
     */
    suspend fun postCommunityComment(
        session: TrackingSession,
        mediaKind: String,
        remoteId: Long?,
        text: String,
        score: Float? = null,
    ) {
        val body = text.trim()
        require(body.isNotEmpty()) { "请输入内容" }
        require(supportsCommunityPosting(session.service)) { "此网站暂不支持直接发表评论" }
        when (session.service) {
            1 -> {
                val id = requireNotNull(remoteId) { "Shikimori 需要关联具体作品" }
                val linkedType = if (mediaKind == "VIDEO") "Anime" else "Manga"
                request("https://shikimori.io/api/topics", "POST", session = session, body = buildJsonObject {
                    put("topic", buildJsonObject {
                        put("body", body)
                        put("forum_id", 1)
                        put("linked_id", id)
                        put("linked_type", linkedType)
                        put("title", body.lineSequence().firstOrNull()?.take(48) ?: "评论")
                        put("type", "Topic")
                    })
                })
            }
            2 -> {
                if (remoteId != null) {
                    val escaped = Json.encodeToString(kotlinx.serialization.serializer<String>(), body)
                    val scorePart = score?.takeIf { it > 0f }?.let { ", score: $it" }.orEmpty()
                    graphql("mutation { SaveMediaListEntry(mediaId: $remoteId, notes: $escaped$scorePart) { id } }", session)
                } else {
                    val escaped = Json.encodeToString(kotlinx.serialization.serializer<String>(), body)
                    graphql("mutation { SaveTextActivity(text: $escaped) { id } }", session)
                }
            }
            4 -> {
                val id = requireNotNull(remoteId) { "Kitsu 需要关联具体作品" }
                val type = if (mediaKind == "VIDEO") "anime" else "manga"
                request("https://kitsu.app/api/edge/media-reactions", "POST", session = session, body = buildJsonObject {
                    put("data", buildJsonObject {
                        put("type", "mediaReactions")
                        put("attributes", buildJsonObject { put("reaction", body.take(140)) })
                        put("relationships", buildJsonObject {
                            put(type, buildJsonObject {
                                put("data", buildJsonObject { put("type", type); put("id", id.toString()) })
                            })
                            if (session.userId.isNotBlank()) {
                                put("user", buildJsonObject {
                                    put("data", buildJsonObject { put("type", "users"); put("id", session.userId) })
                                })
                            }
                        })
                    })
                })
            }
            5 -> {
                val id = requireNotNull(remoteId) { "Bangumi 需要关联具体作品" }
                val existing = entry(session, id, mediaKind)
                val payload = buildJsonObject {
                    put("type", existing?.remoteStatus?.toIntOrNull() ?: 2)
                    if (score != null && score > 0f) put("rate", score.roundToInt())
                    put("comment", body)
                }
                request("https://api.bgm.tv/v0/users/-/collections/$id", if (existing != null) "PATCH" else "POST",
                    session = session, body = payload)
            }
        }
    }

    /** Replies to an existing comment/activity/topic thread on AniList or Shikimori. */
    suspend fun replyToCommunityThread(
        session: TrackingSession,
        targetId: String,
        isForumThread: Boolean,
        text: String,
    ) {
        val body = text.trim()
        require(body.isNotEmpty() && targetId.isNotBlank()) { "请输入回复内容" }
        when (session.service) {
            1 -> {
                val id = requireNotNull(targetId.toLongOrNull()) { "无效的话题 ID" }
                request("https://shikimori.io/api/comments", "POST", session = session, body = buildJsonObject {
                    put("comment", buildJsonObject {
                        put("body", body)
                        put("commentable_id", id)
                        put("commentable_type", "Topic")
                    })
                })
            }
            2 -> {
                val id = requireNotNull(targetId.toLongOrNull()) { "无效的讨论 ID" }
                val escaped = Json.encodeToString(kotlinx.serialization.serializer<String>(), body)
                val mutation = if (isForumThread) {
                    "mutation { SaveThreadComment(threadId: $id, comment: $escaped) { id } }"
                } else {
                    "mutation { SaveActivityReply(activityId: $id, text: $escaped) { id } }"
                }
                graphql(mutation, session)
            }
            else -> error("此网站暂不支持直接回复讨论")
        }
    }

    private suspend fun tmdbIdentify(session: TrackingSession): TrackingSession {
        val data = tmdb(session, "/account")
        val id = requireNotNull(data.str("id")) { "网站未返回账号身份" }
        require(id.toLongOrNull()?.let { it > 0 } == true) { "网站返回了无效的账号身份" }
        val avatar = data.obj("avatar")
        val avatarUrl = avatar.obj("tmdb").str("avatar_path")?.takeIf { it.isNotBlank() }?.let { "$TMDB_AVATAR$it" }
            ?: avatar.obj("gravatar").str("hash")?.takeIf { it.isNotBlank() }?.let { "https://www.gravatar.com/avatar/$it" }
        return session.copy(userId = id,
            username = data.str("username")?.takeIf { it.isNotBlank() } ?: data.str("name")?.takeIf { it.isNotBlank() } ?: id,
            avatarUrl = avatarUrl)
    }

    /** TMDB has no list entry: a title is planned while on the watchlist, and watched once rated without being on it. */
    private suspend fun tmdbEntry(session: TrackingSession, id: Long): TrackingEntry? {
        val (tmdbId, isTv) = tmdbDecode(id)
        val data = tmdb(session, "/${tmdbPath(isTv)}/$tmdbId/account_states", missing = true) as? JsonObject ?: return null
        val watchlist = data["watchlist"]?.jsonPrimitive?.booleanOrNull == true
        val score = (data["rated"] as? JsonObject)?.decimal("value") ?: 0f
        if (!watchlist && score <= 0f) return null
        return TrackingEntry(id, status = if (watchlist) "PLANNED" else "COMPLETED", score = score,
            remoteStatus = if (watchlist) "watchlist" else "watched")
    }

    private suspend fun tmdbCollection(session: TrackingSession, kind: String, status: String, page: Int): List<TrackingCollectionItem> {
        val list = when (status) { "PLANNED" -> "watchlist"; "COMPLETED" -> "rated"; else -> return emptyList() }
        return tmdbScopes(kind).flatMap { isTv ->
            tmdbList(session, list, isTv, page).map { (item, score) ->
                TrackingCollectionItem(item, TrackingEntry(item.remoteId, status = status, score = score,
                    remoteStatus = if (list == "watchlist") "watchlist" else "watched"))
            }
        }
    }

    /** Progress and notes are not kept by TMDB, so they are dropped from the returned entry. */
    private suspend fun tmdbUpdate(session: TrackingSession, value: TrackingEntry): TrackingEntry {
        val (tmdbId, isTv) = tmdbDecode(value.remoteId)
        val planned = value.status == "PLANNED"
        tmdb(session, "/account/${session.userId}/watchlist", "POST", body = buildJsonObject {
            put("media_type", tmdbPath(isTv)); put("media_id", tmdbId); put("watchlist", planned)
        })
        val score = if (value.score > 0f) ((value.score * 2).roundToInt() / 2f).coerceIn(0.5f, 10f) else 0f
        if (score > 0f) {
            tmdb(session, "/${tmdbPath(isTv)}/$tmdbId/rating", "POST", body = buildJsonObject { put("value", score) })
        } else {
            tmdb(session, "/${tmdbPath(isTv)}/$tmdbId/rating", "DELETE", missing = true)
        }
        return value.copy(progress = 0, note = "", score = score, remoteStatus = if (planned) "watchlist" else "watched")
    }

    /**
     * Seeds are the best-rated titles (topped up from the watchlist), and each seed's TMDB recommendations are
     * interleaved so one seed does not fill the page. Titles already rated or on the watchlist are left out.
     */
    private suspend fun tmdbRecommendations(session: TrackingSession): TrackingPage = coroutineScope {
        val lists = listOf("rated" to false, "rated" to true, "watchlist" to false, "watchlist" to true)
            .map { (list, isTv) -> async { list to tmdbList(session, list, isTv, 1) } }.awaitAll()
        val rated = lists.filter { it.first == "rated" }.flatMap { it.second }.sortedByDescending { it.second }.map { it.first }
        val watchlist = lists.filter { it.first == "watchlist" }.flatMap { it.second }.map { it.first }
        val known = (rated + watchlist).mapTo(HashSet()) { it.remoteId }
        val seeds = (rated + watchlist).distinctBy { it.remoteId }.take(TMDB_SEEDS)
        val batches = seeds.map { seed ->
            async {
                val (tmdbId, isTv) = tmdbDecode(seed.remoteId)
                tmdbReadTitlePage(session, "/${tmdbPath(isTv)}/$tmdbId/recommendations", emptyMap()).arr("results")
                    .mapNotNull { (it as? JsonObject)?.let { row -> catalog.tmdbItem(row, isTv) } }
            }
        }.awaitAll()
        val items = (0 until (batches.maxOfOrNull { it.size } ?: 0)).flatMap { index -> batches.mapNotNull { it.getOrNull(index) } }
            .filter { it.remoteId !in known }.distinctBy { it.remoteId }
        TrackingPage(items.take(20), hasMore = false)
    }

    /** One page of an account list, with the user's rating (0 on the watchlist). */
    private suspend fun tmdbList(session: TrackingSession, list: String, isTv: Boolean, page: Int): List<Pair<TrackingMetadata, Float>> =
        tmdbReadTitlePage(session, "/account/${session.userId}/$list/${if (isTv) "tv" else "movies"}", params = mapOf("page" to "$page",
            "sort_by" to "created_at.desc")).arr("results").mapNotNull { raw ->
            val row = raw as? JsonObject ?: return@mapNotNull null
            catalog.tmdbItem(row, isTv)?.let { it to (row.decimal("rating") ?: 0f) }
        }

    private suspend fun tmdbReadTitlePage(session: TrackingSession, path: String, params: Map<String, String>): JsonObject {
        val language = titleLanguage() ?: return tmdb(session, path, params = params)
        return tmdbTitlePage("en-US", language) { tag -> tmdb(session, path, params = params + ("language" to tag)) }
    }

    private fun tmdbScopes(kind: String) = when (kind) { "VIDEO_MOVIE" -> listOf(false); "VIDEO_TV" -> listOf(true); else -> listOf(false, true) }
    private fun tmdbDecode(id: Long): Pair<Long, Boolean> = (id shr 1) to (id and 1L == 1L)
    private fun tmdbPath(isTv: Boolean) = if (isTv) "tv" else "movie"

    /**
     * TMDB v3 takes the API key and session as query parameters, so its failures are reported without the URL to keep
     * both out of messages and logs.
     */
    private suspend fun tmdb(session: TrackingSession?, path: String, method: String = "GET", params: Map<String, String> = emptyMap(),
        body: JsonElement? = null, missing: Boolean = false): JsonObject {
        val auth = mapOf("api_key" to config(TMDB).clientId) + (session?.let { mapOf("session_id" to it.accessToken) } ?: emptyMap())
        val result = request("$TMDB_API$path", method, auth + params, body = body, missing = missing, redact = true)
        return result as? JsonObject ?: if (missing) JsonObject(emptyMap()) else error("网站返回了无效的数据")
    }

    private suspend fun bangumiUserHandle(session: TrackingSession): String =
        session.accountHandle?.takeIf { it.isNotBlank() }
            ?: resolvedBangumiHandles[session.userId]
            ?: session.userId

    private suspend fun resolveBangumiHandleFromMe(session: TrackingSession): String? {
        if (session.accountHandle != null || resolvedBangumiHandles.containsKey(session.userId)) return null
        val handle = runCatching {
            request("https://api.bgm.tv/v0/me", session = session).jsonObject.str("username")?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: return null
        resolvedBangumiHandles[session.userId] = handle
        return handle.takeIf { it != session.userId }
    }

    private suspend fun bangumiEntry(session: TrackingSession, id: Long, kind: String): TrackingEntry? {
        val handle = bangumiUserHandle(session)
        var raw = request("https://api.bgm.tv/v0/users/$handle/collections/$id", session = session, missing = true)
        if (raw !is JsonObject) {
            val resolved = resolveBangumiHandleFromMe(session)
            if (resolved != null) {
                raw = request("https://api.bgm.tv/v0/users/$resolved/collections/$id", session = session, missing = true)
            }
        }
        return (raw as? JsonObject)?.let { parseEntry(5, id, it, kind) }
    }

    private suspend fun bangumiCollection(session: TrackingSession, wire: String, kind: String, offset: Int): List<JsonObject> {
        val params = mapOf("type" to wire, "subject_type" to if (kind == "VIDEO") "2" else "1", "limit" to "20", "offset" to "$offset")
        val handle = bangumiUserHandle(session)
        val raw = request("https://api.bgm.tv/v0/users/$handle/collections", params = params, session = session, missing = true)
        val data = if (raw is JsonObject) raw else {
            val resolved = resolveBangumiHandleFromMe(session) ?: return emptyList()
            request("https://api.bgm.tv/v0/users/$resolved/collections", params = params, session = session, missing = true)
                as? JsonObject ?: return emptyList()
        }
        return data.arr("data").map { it.jsonObject }
    }

    private suspend fun bangumiUpdateEpisodes(session: TrackingSession, subjectId: Long, progress: Int, clearAfter: Boolean) {
        val raw = request(
            "https://api.bgm.tv/v0/users/-/collections/$subjectId/episodes",
            params = mapOf("episode_type" to "0", "limit" to "1000"),
            session = session,
            missing = true,
        ) as? JsonObject ?: return
        val episodes = raw.arr("data").mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val ep = obj.obj("episode")
            val epId = ep.number("id") ?: return@mapNotNull null
            val sort = ep.decimal("sort") ?: ep.decimal("ep") ?: Float.MAX_VALUE
            val type = obj.integer("type") ?: 0
            Triple(epId, sort, type)
        }.sortedBy { it.second }
        if (episodes.isEmpty()) return
        val targetCount = progress.coerceIn(0, episodes.size)
        val toWatch = episodes.take(targetCount).filter { it.third != 2 }.map { it.first }
        if (toWatch.isNotEmpty()) {
            request(
                "https://api.bgm.tv/v0/users/-/collections/$subjectId/episodes",
                "PATCH",
                session = session,
                body = buildJsonObject {
                    put("episode_id", buildJsonArray { toWatch.forEach { add(it) } })
                    put("type", 2)
                },
            )
        }
        if (clearAfter) {
            val toClear = episodes.drop(targetCount).filter { it.third == 2 }.map { it.first }
            if (toClear.isNotEmpty()) {
                request(
                    "https://api.bgm.tv/v0/users/-/collections/$subjectId/episodes",
                    "PATCH",
                    session = session,
                    body = buildJsonObject {
                        put("episode_id", buildJsonArray { toClear.forEach { add(it) } })
                        put("type", 0)
                    },
                )
            }
        }
    }

    private suspend fun mangaUpdatesEntry(session: TrackingSession, id: Long): TrackingEntry? {
        val lists = request("https://api.mangaupdates.com/v1/lists", session = session).jsonArray
        for (list in lists) {
            val record = list.jsonObject
            val listId = record.number("list_id") ?: continue
            var page = 1
            while (true) {
                val items = request("https://api.mangaupdates.com/v1/lists/$listId/search", "POST", session = session,
                    body = buildJsonObject { put("page", page); put("perpage", 100) }).jsonObject.arr("results")
                val found = items.map { it.jsonObject.obj("record") }.firstOrNull { it.obj("series").number("id") == id }
                if (found != null) {
                    val rating = request("https://api.mangaupdates.com/v1/series/$id/rating", session = session, missing = true)
                    val score = (rating as? JsonObject)?.let { it.decimal("rating") ?: it.decimal("user_rating") } ?: 0f
                    return TrackingEntry(id, status = canonical(6, "$listId"), progress = found.obj("status").integer("chapter") ?: 0,
                        score = score, remoteStatus = "$listId")
                }
                if (items.size < 100) break
                page++
            }
        }
        return null
    }

    private suspend fun simklEntry(session: TrackingSession, id: Long, kind: String): TrackingEntry? {
        val scope = simklScope(kind)
        val data = request("https://api.simkl.com/sync/all-items/$scope", session = session).jsonObject
        val entry = data.arr(scope).map { it.jsonObject }.firstOrNull {
            it.obj(if (scope == "movies") "movie" else "show").obj("ids").number("simkl") == id
        } ?: return null
        return TrackingEntry(id, status = canonical(7, entry.str("status")),
            progress = if (scope == "movies") { if (entry.str("status") == "completed") 1 else 0 }
                else entry.integer("watched_episodes_count") ?: 0,
            score = entry.decimal("user_rating") ?: 0f)
    }

    private fun simklScope(kind: String) = when (kind) { "VIDEO_TV" -> "shows"; "VIDEO_MOVIE" -> "movies"; else -> "anime" }
    private fun simklDomain(kind: String) = when (kind) { "VIDEO_TV" -> "tv"; "VIDEO_MOVIE" -> "movies"; else -> "anime" }

    private fun parseEntry(service: Int, id: Long, raw: JsonObject, kind: String): TrackingEntry {
        val j = if (service == 4) raw.obj("attributes") else raw
        return TrackingEntry(id, raw.number("id") ?: id, canonical(service, j.str(if (service == 5) "type" else "status")),
            j.integer(when (service) { 1 -> if (kind == "VIDEO") "episodes" else "chapters"
                3 -> if (kind == "VIDEO") "num_episodes_watched" else "num_chapters_read"
                5 -> "ep_status"; else -> "progress" }) ?: 0,
            (j.decimal(when (service) { 4 -> "ratingTwenty"; 5 -> "rate"; else -> "score" }) ?: 0f) / if (service == 4) 2f else 1f,
            j.str(when (service) { 1 -> "text"; 3 -> "comments"; 5 -> "comment"; else -> "notes" }).orEmpty())
    }

    private fun status(service: Int, name: String, kind: String): String {
        val index = listOf("PLANNED", "READING", "COMPLETED", "ON_HOLD", "DROPPED").indexOf(name)
        if (name == "RE_READING" && service in listOf(1, 2, 8)) return when (service) {
            1 -> "rewatching"; 8 -> "rereading"; else -> "REPEATING"
        }
        require(index >= 0) { "无效的追踪状态" }
        return statuses(service, kind)[index]
    }

    private fun canonical(service: Int, value: String?): String {
        if (value in listOf("rewatching", "REPEATING")) return "RE_READING"
        val index = statuses(service, "MANGA").indexOf(value).takeIf { it >= 0 }
            ?: statuses(service, "VIDEO").indexOf(value).takeIf { it >= 0 } ?: 0
        return listOf("PLANNED", "READING", "COMPLETED", "ON_HOLD", "DROPPED")[index]
    }

    private fun statuses(service: Int, kind: String): List<String> = when (service) {
        1 -> listOf("planned", "watching", "completed", "on_hold", "dropped")
        2 -> listOf("PLANNING", "CURRENT", "COMPLETED", "PAUSED", "DROPPED")
        3 -> if (kind == "VIDEO") listOf("plan_to_watch", "watching", "completed", "on_hold", "dropped")
            else listOf("plan_to_read", "reading", "completed", "on_hold", "dropped")
        4 -> listOf("planned", "current", "completed", "on_hold", "dropped")
        5 -> listOf("1", "3", "2", "4", "5")
        6 -> listOf("1", "0", "2", "4", "3")
        8 -> listOf("plan_to_read", "reading", "completed", "paused", "dropped")
        11 -> listOf("5", "1", "2", "3", "4")
        7 -> listOf("plantowatch", "watching", "completed", "hold", "dropped")
        // TMDB only has the watchlist (planned) and ratings; on hold and dropped are simply off the watchlist.
        TMDB -> listOf("watchlist", "watching", "watched", "none", "none")
        else -> error("Unsupported account")
    }

    private suspend fun graphql(query: String, session: TrackingSession, allowMissing: Boolean = false): JsonObject {
        val response = request("https://graphql.anilist.co", "POST", session = session,
            body = buildJsonObject { put("query", query) }, missing = allowMissing)
        if (allowMissing && response is JsonNull) return JsonObject(emptyMap())
        val result = response.jsonObject
        val errors = result.arr("errors")
        check(errors.isEmpty() || allowMissing && errors.all { it.jsonObject.integer("status") == 404 }) { "AniList 请求失败" }
        return result.obj("data")
    }

    private suspend fun tokenRequest(endpoint: String, params: Map<String, String>, json: Boolean = false): JsonObject =
        request(endpoint, "POST", body = if (json) JsonObject(params.mapValues { JsonPrimitive(it.value) }) else null,
            form = if (json) null else params).jsonObject

    private suspend fun request(url: String, method: String = "GET", params: Map<String, String> = emptyMap(),
        session: TrackingSession? = null, body: JsonElement? = null, form: Map<String, String>? = null, missing: Boolean = false,
        redact: Boolean = false): JsonElement {
        val response = client.request(url) {
            this.method = HttpMethod.parse(method)
            expectSuccess = !missing && !redact
            params.forEach { (key, value) -> parameter(key, value) }
            header("User-Agent", "Kototoro/1.0 (https://github.com/skepsun/Kototoro)")
            if (session != null) {
                bearerAuth(session.accessToken)
                if (session.service == 7) header("simkl-api-key", config(7).clientId)
                if (session.service == 4) { header("Accept", "application/vnd.api+json"); contentType(ContentType.parse("application/vnd.api+json")) }
            }
            if (body != null) {
                jsonBody(body)
                if (session?.service == 4) contentType(ContentType.parse("application/vnd.api+json"))
            }
            if (form != null) setBody(FormDataContent(Parameters.build { form.forEach { (key, value) -> append(key, value) } }))
        }
        if (missing && response.status == HttpStatusCode.NotFound) return JsonNull
        if (!response.status.isSuccess()) {
            if (redact) throw RedactedResponseException(response)
            throw io.ktor.client.plugins.ClientRequestException(response, "")
        }
        val text = response.bodyAsText()
        val result = if (text.isBlank()) JsonObject(emptyMap()) else Json.parseToJsonElement(text)
        if (result is JsonObject) {
            check(result.str("status") != "exception") { "网站拒绝了本次操作，请重新读取记录后重试" }
            val missingItems = result["not_found"] as? JsonObject
            check(missing || missingItems == null || missingItems.values.none { it is JsonArray && it.isNotEmpty() }) {
                "网站找不到所选作品，请重新选择关联条目"
            }
        }
        return result
    }

    private fun tokenSession(service: Int, data: JsonObject) = TrackingSession(service,
        requireNotNull(data.str("access_token")) { "网站未返回有效授权" }, data.str("refresh_token"))
    private fun site(session: TrackingSession) = PublicTrackingSite.entries.first { it.id == session.service }
    private fun config(service: Int) = configs[service]?.takeIf { it.clientId.isNotBlank() } ?: error("此网站缺少应用授权配置")
    private fun redirect(service: Int) = "kototoro://${when (service) { 1 -> "shikimori"; 2 -> "anilist"; 3 -> "mal"; 5 -> "bangumi"; 7 -> "simkl"; TMDB -> "tmdb"; else -> error("Unsupported OAuth") }}-auth"
    private fun oauthEndpoints(service: Int): Pair<String, String> = when (service) {
        1 -> "https://shikimori.io/oauth/authorize" to "https://shikimori.io/oauth/token"
        2 -> "https://anilist.co/api/v2/oauth/authorize" to "https://anilist.co/api/v2/oauth/token"
        3 -> "https://myanimelist.net/v1/oauth2/authorize" to "https://myanimelist.net/v1/oauth2/token"
        5 -> "https://bgm.tv/oauth/authorize" to "https://bgm.tv/oauth/access_token"
        7 -> "https://simkl.com/oauth/authorize" to "https://api.simkl.com/oauth/token"
        else -> error("此网站使用账号密码登录")
    }

    private companion object {
        const val TMDB = 9
        const val TMDB_SEEDS = 4
        const val TMDB_API = "https://api.themoviedb.org/3"
        const val TMDB_WEB = "https://www.themoviedb.org"
        const val TMDB_AVATAR = "https://image.tmdb.org/t/p/w185"
        const val MAL_SUGGESTION_FIELDS = "id,title,alternative_titles,main_picture,mean,start_date,genres,num_episodes,media_type"
    }
}

/** An HTTP failure whose message carries only the status, never the request URL (which may hold keys or sessions). */
class RedactedResponseException internal constructor(response: HttpResponse) : ResponseException(response, "") {
    override val message: String = "HTTP ${response.status.value}"
}
