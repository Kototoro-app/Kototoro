package org.skepsun.kototoro.scrobbling.comick.data

import androidx.room.withTransaction
import io.ktor.client.plugins.ResponseException
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.network.BaseHttpClient
import org.skepsun.kototoro.core.network.createKtorOkHttpClient
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.scrobbling.common.data.ScrobblerRepository
import org.skepsun.kototoro.scrobbling.common.data.ScrobblerStorage
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingEntity
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerContent
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerContentInfo
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerType
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerUser
import org.skepsun.kototoro.tracking.discovery.PublicTrackingApi
import org.skepsun.kototoro.tracking.discovery.PublicTrackingSite
import org.skepsun.kototoro.tracking.discovery.TrackingAccountApi
import org.skepsun.kototoro.tracking.discovery.TrackingCollectionItem
import org.skepsun.kototoro.tracking.discovery.TrackingEntry
import org.skepsun.kototoro.tracking.discovery.TrackingMetadata
import org.skepsun.kototoro.tracking.discovery.TrackingSession
import org.skepsun.kototoro.tracking.discovery.isComicKRefreshUnsent
import org.skepsun.kototoro.tracking.domain.encodeTrackerTitles
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLHandshakeException

/**
 * Android account host around the shared ComicK API. The database uses a local row identifier
 * and the full reversible catalog ID independently; HID and progress are also retained verbatim.
 * No chapter-count-based report ever writes to ComicK.
 */
@Singleton
class ComickRepository @Inject constructor(
    @BaseHttpClient private val baseClient: OkHttpClient,
    @ScrobblerType(ScrobblerService.COMICK) private val storage: ScrobblerStorage,
    private val db: MangaDatabase,
) : ScrobblerRepository {
    private val lock = Mutex()
    private val credentials = ComickCredentialStore(storage)
    private val service = ScrobblerService.COMICK
    private val site = PublicTrackingSite.COMICK
    // Account credentials must not pass through a source host rewrite, challenge handler,
    // cURL logger or user-controlled certificate verification bypass. Retain network routing
    // preferences but give the official API its own strict TLS transport.
    private val http by lazy {
        createKtorOkHttpClient(OkHttpClient.Builder()
            .proxySelector(baseClient.proxySelector)
            .proxyAuthenticator(baseClient.proxyAuthenticator)
            .dns(baseClient.dns)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .cookieJar(CookieJar.NO_COOKIES)
            .build())
    }
    private val api by lazy { TrackingAccountApi(http, emptyMap()) }
    private val catalog by lazy { PublicTrackingApi(http) }
    val pageSize: Int get() = site.pageSize

    override val oauthUrl: String get() = error("ComicK OAuth must be started asynchronously")
    private val session: TrackingSession?
        get() = credentials.read(SESSION)?.let { runCatching { Json.decodeFromString<TrackingSession>(it) }.getOrNull() }
            ?.takeIf { it.service == service.id && it.accessToken.isNotBlank() &&
                runCatching { UUID.fromString(it.userId).toString().equals(it.userId, ignoreCase = true) }.getOrDefault(false) &&
                it.grantedScopes.orEmpty().split(' ').contains("library:read") }
    override val isAuthorized: Boolean get() = session != null
    val canWrite: Boolean get() = session?.canWriteComick == true
    override val cachedUser: ScrobblerUser? get() = session?.toUser()

    private fun saveSession(value: TrackingSession?) =
        credentials.write(SESSION, value?.let { Json.encodeToString(it) })

    suspend fun beginAuthorization(): String = lock.withLock {
        val state = randomToken()
        val verifier = randomToken()
        credentials.write(PENDING, "${System.currentTimeMillis()}\n$state\n$verifier")
        api.authorizationUrl(service.id, state, verifier)
    }

    override suspend fun authorize(code: String?) = lock.withLock {
        val pending = credentials.read(PENDING)?.split('\n', limit = 3)
            ?: error("No pending ComicK authorization")
        require(pending.size == 3 &&
            System.currentTimeMillis() - (pending[0].toLongOrNull() ?: 0L) in 0..600_000L)
        val callback = requireNotNull(code)
        val uri = android.net.Uri.parse(callback)
        require(uri.getQueryParameters("state").singleOrNull() == pending[1]) { "ComicK callback state did not match" }
        // A matching callback is single-use even when the token endpoint rejects it.
        credentials.write(PENDING, null)
        val candidate = api.authorizeComickCallback(callback, pending[1], pending[2])
        require(candidate.service == service.id && candidate.userId.isNotBlank())
        // The session is gone after a failed token rotation, but reconnecting that account is not a switch.
        val previousAccount = session?.userId ?: credentials.read(ACCOUNT)
        if (previousAccount != null && previousAccount != candidate.userId) {
            // Independent public catalog bindings remain intact; account snapshots cannot survive a switch.
            db.getScrobblingDao().deleteByScrobbler(service.id)
        }
        credentials.write(ACCOUNT, candidate.userId)
        saveSession(candidate)
    }

    override suspend fun loadUser(): ScrobblerUser = lock.withLock {
        val profile = authenticated { api.profile(it) }
        require(profile.userId == session?.userId)
        saveSession(profile)
        profile.toUser()
    }

    override fun logout() {
        saveSession(null)
        credentials.write(PENDING, null)
        credentials.write(ACCOUNT, null)
    }

    override suspend fun disconnect(): Unit = lock.withLock {
        val current = session
        // Clear device state even when the remote revoke endpoint is unavailable.
        try {
            if (current != null) api.revokeComick(current)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Local access has ended; a failed server revoke must not retain usable credentials.
        } finally {
            logout()
            db.getScrobblingDao().deleteByScrobbler(service.id)
        }
    }

    override suspend fun unregister(mangaId: Long) = lock.withLock {
        db.getScrobblingDao().detachLocalBindings(service.id, mangaId)
    }

    override suspend fun findContent(query: String, offset: Int, isAnime: Boolean): List<ScrobblerContent> =
        catalog.search(site, query, if (isAnime) "VIDEO" else "MANGA", offset / pageSize + 1).map { it.content() }

    override suspend fun getContentInfo(id: Long): ScrobblerContentInfo = lock.withLock {
        metadata(id).info()
    }

    suspend fun getRecommendations(weekly: Boolean, page: Int): List<ScrobblerContent> =
        catalog.sectionPage(site, "MANGA", org.skepsun.kototoro.tracking.discovery.TrackingQuery(
            if (weekly) org.skepsun.kototoro.tracking.discovery.TrackingSectionIds.WEEKLY
            else org.skepsun.kototoro.tracking.discovery.TrackingSectionIds.POPULAR,
            page = page + 1,
        )).items.map { it.content() }

    private suspend fun metadata(id: Long, kindHint: String? = null): TrackingMetadata {
        val snapshot = try {
            catalog.comickDetails(id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val kind = kindHint ?: snapshot?.mediaKind ?: db.getScrobblingDao()
            .findAllByTargetId(service.id, id).firstOrNull()?.kind()
        if (session != null && kind != null) {
            return authenticated { api.comickDetails(it, id, kind) }.also {
                require(it.remoteId == id && it.mediaKind == kind)
            }
        }
        return requireNotNull(snapshot) { "Open this title again in ComicK search or reconnect your account" }
    }

    override suspend fun createRate(mangaId: Long, content: ScrobblerContent) = lock.withLock {
        require(mangaId != 0L)
        val expected = when (content.mediaType) {
            "anime" -> "VIDEO"
            "manga" -> "MANGA"
            else -> null
        }
        val metadata = metadata(content.id, expected)
        require(expected == null || metadata.mediaKind == expected) { "ComicK title type changed" }
        val existing = authenticated { current ->
            api.entry(current, metadata.remoteId, metadata.mediaKind)
        }
        if (existing == null && !canWrite) {
            // A read-only grant cannot add the title to the account; the caller still keeps its local binding.
            db.getScrobblingDao().detachLocalBindings(service.id, mangaId, keepTargetId = metadata.remoteId)
            return@withLock
        }
        val entry = existing ?: authenticated(retry = false) { current ->
            requireNotNull(api.editComick(current, metadata.remoteId, status = "PLANNED", existing = false))
        }
        require(entry.remoteId == metadata.remoteId && entry.rawHid ==
            org.skepsun.kototoro.tracking.discovery.ComicKTitleId.decode(metadata.remoteId))
        db.withTransaction {
            val dao = db.getScrobblingDao()
            val old = dao.findAllByScrobbler(service.id)
            val id = allocateComickRowId(old, metadata.remoteId)
            val entity = entity(metadata, entry, id, mangaId)
            // Do not delete the user's remote entry. Keep a previous title in the account list.
            dao.detachLocalBindings(service.id, mangaId, keepTargetId = metadata.remoteId)
            old.filter { it.targetId == metadata.remoteId && (it.mangaId == 0L || it.mangaId == mangaId) }
                .forEach { dao.delete(it) }
            dao.upsert(entity)
        }
    }

    /** Deliberately never used for decimal/unknown progress. */
    override suspend fun updateRate(rateId: Int, mangaId: Long, chapter: Int) =
        error("ComicK progress requires a precise explicit edit")

    override suspend fun reportChapterProgress(entry: ScrobblingEntity, chapter: Int) = Unit

    override suspend fun updateRate(rateId: Int, mangaId: Long, rating: Float, status: String?, comment: String?) {
        updateExplicit(mangaId, targetId = null, rateId = rateId, progress = null, rating = rating, status = status)
    }

    suspend fun updateExplicit(
        mangaId: Long, targetId: Long?, rateId: Int? = null,
        progress: String?, rating: Float?, status: String?,
    ) = lock.withLock {
        val dao = db.getScrobblingDao()
        val record = requireNotNull(dao.findByLocalManga(service.id, mangaId))
        require(targetId == null || record.targetId == targetId)
        require(rateId == null || rateId == record.id)
        require(!record.remoteHid.isNullOrBlank())
        require(progress == null || isComickExplicitProgress(progress))
        val metadata = metadata(record.targetId, record.kind())
        require(metadata.mediaKind == record.kind())
        val previous = authenticated { api.entry(it, record.targetId, record.kind()) }
            ?: error("ComicK library entry no longer exists")
        require(previous.rawHid == record.remoteHid && previous.remoteId == record.targetId)
        // Only apply explicitly changed fields. In particular, a status or rating edit cannot reset
        // a fractional chapter, unknown chapter, or last-read volume.
        val changedRating = rating?.takeIf { kotlin.math.abs(it - record.rating) > 0.00001f }?.times(10f)?.let {
            val integral = kotlin.math.round(it)
            require(kotlin.math.abs(integral - it) < 0.00001f) { "ComicK supports integer scores from 1 to 10" }
            integral
        }
        val changedStatus = status?.takeIf { it != record.status }
        val changedProgress = progress?.takeIf { it != record.rawProgress }
        val confirmed = if (changedRating != null || changedStatus != null || changedProgress != null) {
            authenticated(retry = false) {
                require(it.canWriteComick) { "ComicK library write permission is required" }
                requireNotNull(api.editComick(it, record.targetId, status = changedStatus, score = changedRating,
                    progress = changedProgress, existing = true, expectedEntry = previous, checkExpected = true))
            }
        } else previous
        require(confirmed.rawHid == record.remoteHid && confirmed.remoteId == record.targetId)
        db.withTransaction {
            dao.findAllByTargetId(service.id, record.targetId).forEach { owner ->
                check(owner.remoteHid == confirmed.rawHid)
                dao.upsert(entity(metadata, confirmed, owner.id, owner.mangaId))
            }
        }
    }

    suspend fun syncLibraryFromRemote(): Int = lock.withLock {
        val entries = authenticated { current ->
            buildList<TrackingCollectionItem> {
                for (kind in listOf("MANGA", "VIDEO")) {
                    var page = 1
                    while (true) {
                        val result = api.comickCollectionPage(current, kind, "ALL", page)
                        addAll(result.items)
                        if (!result.hasMore) break
                        check(page < 1000) { "ComicK library pagination did not complete" }
                        page++
                    }
                }
            }
        }
        // Replace only after both media kinds finish; a failed/paged read cannot erase account rows.
        require(entries.all { it.entry.remoteId == it.item.remoteId &&
            it.entry.rawHid == org.skepsun.kototoro.tracking.discovery.ComicKTitleId.decode(it.item.remoteId) })
        val distinct = entries.distinctBy { it.item.remoteId }
        db.withTransaction {
            val dao = db.getScrobblingDao()
            val existing = dao.findAllByScrobbler(service.id)
            val reserved = existing.toMutableList()
            distinct.forEach { (item, entry) ->
                val owners = existing.filter { it.targetId == item.remoteId }
                require(owners.all { it.remoteHid == entry.rawHid }) { "ComicK catalog identity mismatch" }
                val id = allocateComickRowId(reserved, item.remoteId)
                if (owners.isEmpty()) {
                    val row = entity(item, entry, id, 0L)
                    reserved.add(row)
                    dao.upsert(row)
                } else {
                    owners.forEach { owner -> if (owner.id != id) dao.delete(owner) }
                    owners.distinctBy { it.mangaId }.forEach { owner ->
                        val row = entity(item, entry, id, owner.mangaId)
                        reserved.add(row)
                        dao.upsert(row)
                    }
                }
            }
            val present = distinct.mapTo(hashSetOf()) { it.item.remoteId }
            existing.filter { it.targetId !in present }.forEach { dao.delete(it) }
        }
        distinct.size
    }

    private suspend fun <T> authenticated(retry: Boolean = true, block: suspend (TrackingSession) -> T): T {
        val current = requireNotNull(session) { "Connect your ComicK account first" }
        try {
            return block(current)
        } catch (e: ResponseException) {
            if (!retry || e.response.status != HttpStatusCode.Unauthorized || current.refreshToken.isNullOrBlank()) throw e
            return block(rotate(current))
        }
    }

    /**
     * Tokens rotate as a pair, so a failed exchange must never replay a possibly spent refresh token. Leaving
     * the screen cannot interrupt the exchange, and the old pair is kept when the request was never processed.
     */
    private suspend fun rotate(current: TrackingSession): TrackingSession = withContext(NonCancellable) {
        saveSession(null)
        try {
            val updated = api.refresh(current)
            require(updated.userId == current.userId && updated.service == service.id)
            saveSession(updated)
            updated
        } catch (e: Exception) {
            if (isComicKRefreshUnsent(e) { it is IOException && it.isConnectFailure() }) saveSession(current)
            throw e
        }
    }

    private fun IOException.isConnectFailure() = this is ConnectException || this is UnknownHostException ||
        this is NoRouteToHostException || this is SSLHandshakeException

    private fun TrackingSession.toUser(): ScrobblerUser = ScrobblerUser(
        // This numeric value is presentation-only. The unmodified account ID remains in TrackingSession.
        id = UUID.nameUUIDFromBytes(userId.toByteArray()).mostSignificantBits,
        nickname = username.ifBlank { "ComicK" }, avatar = avatarUrl, service = this@ComickRepository.service,
    )

    private fun TrackingMetadata.content() = ScrobblerContent(
        id = remoteId, name = title, altName = alternateTitles.firstOrNull(), cover = coverUrl,
        url = url, mediaType = if (mediaKind == "VIDEO") "anime" else "manga",
        score = score, scoreMax = scoreMax, startYear = year, titleVariants = titleVariants,
        // ComicK's latest known chapter is not a final series total.
    )

    private fun TrackingMetadata.info() = ScrobblerContentInfo(
        id = remoteId, name = title, cover = coverUrl.orEmpty(), url = url,
        descriptionHtml = description.orEmpty(), contentType = if (mediaKind == "VIDEO") ContentType.VIDEO else ContentType.MANGA,
        score = score, tags = tags, authors = authors, titleVariants = titleVariants,
    )

    private fun entity(metadata: TrackingMetadata, entry: TrackingEntry, id: Int, owner: Long) = ScrobblingEntity(
        scrobbler = service.id, id = id, mangaId = owner, targetId = entry.remoteId,
        status = entry.status, chapter = 0, comment = null, rating = (entry.score / 10f).coerceIn(0f, 1f),
        mediaType = if (metadata.mediaKind == "VIDEO") "anime" else "manga",
        remoteTitle = metadata.title, remoteCoverUrl = metadata.coverUrl, remoteUrl = metadata.url,
        remoteTitleVariantsJson = encodeTrackerTitles(metadata.titleVariants),
        remoteHid = requireNotNull(entry.rawHid), rawProgress = entry.rawProgress, rawVolume = entry.rawVolume,
    )

    private fun ScrobblingEntity.kind() = when (mediaType) {
        "anime" -> "VIDEO"
        "manga" -> "MANGA"
        else -> error("Unknown ComicK media type")
    }

    private fun randomToken() = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(ByteArray(32).also(SecureRandom()::nextBytes))

    private companion object {
        const val SESSION = "comick_session"
        const val PENDING = "comick_pending"
        const val ACCOUNT = "comick_account"
    }
}

internal fun isComickExplicitProgress(value: String): Boolean =
    value.length in 1..32 && value.matches(Regex("[0-9]+(?:\\.[0-9]+)?"))

/** Local row keys are independent of the remote Long/HID and never narrowed with toInt(). */
internal fun allocateComickRowId(existing: List<ScrobblingEntity>, targetId: Long): Int {
    val previous = existing.firstOrNull { it.targetId == targetId && it.id > 0 }?.id
    if (previous != null && existing.none { it.id == previous && it.targetId != targetId }) return previous
    val used = existing.mapTo(hashSetOf()) { it.id }
    var candidate = 1
    while (candidate in used) {
        check(candidate < Int.MAX_VALUE)
        candidate++
    }
    return candidate
}
