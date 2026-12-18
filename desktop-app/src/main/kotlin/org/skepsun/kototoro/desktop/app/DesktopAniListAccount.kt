package org.skepsun.kototoro.desktop.app

import io.ktor.client.HttpClient
import io.ktor.client.engine.java.Java
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.library.AniListAdvanceProposal
import org.skepsun.kototoro.core.library.AniListProgressBinding
import org.skepsun.kototoro.core.library.AniListProgressSync
import org.skepsun.kototoro.core.library.AniListSyncResult
import org.skepsun.kototoro.core.library.RoomAniListProgressStore
import org.skepsun.kototoro.tracking.discovery.PublicTrackingApi
import org.skepsun.kototoro.tracking.discovery.TrackingMetadata
import org.skepsun.kototoro.tracking.discovery.PublicTrackingSite
import org.skepsun.kototoro.tracking.domain.TrackingProgressHoldReason
import org.skepsun.kototoro.tracking.domain.TrackingProgressPair
import org.skepsun.kototoro.tracking.discovery.TrackingAccountApi
import org.skepsun.kototoro.tracking.discovery.TrackingSession
import java.io.Closeable

/** Only the display name escapes to Compose. The token belongs to the OS credential store. */
internal class DesktopAniListAccount(
    private val credentials: DesktopDriveCredentialStore,
    private val http: HttpClient = HttpClient(Java) {
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            requestTimeoutMillis = 25_000
        }
    },
    val site: PublicTrackingSite = PublicTrackingSite.ANILIST,
    private val progressAllowed: () -> Boolean = { false },
) : Closeable {
    enum class Failure { CREDENTIAL_STORE, CONNECTION }
    data class Ui(val name: String? = null, val busy: Boolean = false, val failure: Failure? = null)

    private val service = site.id
    private val api = TrackingAccountApi(http, emptyMap())
    private val catalog = PublicTrackingApi(http)

    suspend fun previewLink(url: String, kind: String): TrackingMetadata {
        val id = requireNotNull(when (site) {
            PublicTrackingSite.KITSU -> desktopKitsuCatalogKey(url, kind == "VIDEO")?.let { key ->
                key.toLongOrNull()?.takeIf { it in 1L..Int.MAX_VALUE.toLong() } ?: catalog.kitsuIdForSlug(key, kind)
            }
            else -> catalogId(url, kind)
        })
        require(kind in setOf("MANGA", "NOVEL", "VIDEO"))
        return catalog.details(site, id, kind).also {
            require(it.mediaKind == kind && it.service == service && it.remoteId == id)
        }
    }
    fun acceptsCatalogUrl(url: String, kind: String): Boolean =
        if (site == PublicTrackingSite.KITSU) desktopKitsuCatalogKey(url, kind == "VIDEO") != null
        else catalogId(url, kind) != null

    private fun catalogId(url: String, kind: String): Long? = when (site) {
        PublicTrackingSite.MAL -> desktopMalCatalogId(url, kind == "VIDEO")
        PublicTrackingSite.SHIKIMORI -> desktopShikimoriCatalogId(url, kind)
        PublicTrackingSite.BANGUMI -> desktopBangumiCatalogId(url, kind)
        else -> desktopAniListCatalogId(url, kind == "VIDEO")
    }

    fun text(key: String, vararg args: Any): String = desktopText(key, *args).replace("AniList", site.title)

    private val gate = Mutex()
    private val mutableUi = MutableStateFlow(Ui())
    val ui = mutableUi.asStateFlow()
    private var restored = false
    private var session: TrackingSession? = null
    private var accountEpoch = 0L

    internal class ProgressReview(
        val result: AniListSyncResult,
        internal val branch: String?,
        internal val episodes: Boolean,
        internal val accountEpoch: Long,
    )

    suspend fun compareProgress(database: MangaDatabase, workId: Long, branch: String?, episodes: Boolean, kind: String = if (episodes) "VIDEO" else "MANGA"): ProgressReview =
        withContext(Dispatchers.IO) {
            gate.withLock {
                if (!progressAllowed()) {
                    return@withLock ProgressReview(AniListSyncResult.Stale, branch, episodes, accountEpoch)
                }
                val account = session
                val accountId = account?.userId?.toIntOrNull()
                val remoteId = database.getTrackingSiteDao().findLinksByManga(service, workId).singleOrNull()
                    ?.takeIf { it.isManual && it.remoteId in 1L..Int.MAX_VALUE.toLong() }?.remoteId?.toInt()
                val result = if (account == null || accountId == null || remoteId == null) {
                    AniListSyncResult.Held(TrackingProgressHoldReason.UNKNOWN_PROGRESS, TrackingProgressPair(null, null))
                } else {
                    val store = progressStore(database, branch, episodes)
                    val binding = AniListProgressBinding(workId, accountId, remoteId, store.mappingScope, service, kind)
                    AniListProgressSync(api, store).preview(binding, account)
                }
                ProgressReview(result, branch, episodes, accountEpoch)
            }
        }

    suspend fun confirmProgress(database: MangaDatabase, review: ProgressReview): AniListSyncResult =
        withContext(Dispatchers.IO) {
            gate.withLock {
                val account = session
                val proposal: AniListAdvanceProposal? = (review.result as? AniListSyncResult.Held)?.proposal
                if (!progressAllowed() || account == null || proposal == null || review.accountEpoch != accountEpoch) {
                    return@withLock AniListSyncResult.Stale
                }
                AniListProgressSync(api, progressStore(database, review.branch, review.episodes)).confirmAdvance(proposal, account)
            }
        }

    private fun progressStore(database: MangaDatabase, branch: String?, episodes: Boolean) =
        RoomAniListProgressStore(database, branch, episodes, service) {
            if (progressAllowed()) session?.userId?.toIntOrNull() else null
        }

    suspend fun restore() = guarded {
        if (restored) return@guarded
        try {
            session = credentials.read()?.let { Json.decodeFromString<TrackingSession>(it).validated() }
            restored = true
            mutableUi.value = Ui(name = session?.username)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            mutableUi.value = Ui(failure = Failure.CREDENTIAL_STORE)
        }
    }

    val acceptsPassword: Boolean get() = site == PublicTrackingSite.KITSU

    suspend fun connect(token: String) = connectWith {
        require(token.trim().length in 1..2048)
        api.connectToken(service, token)
    }

    suspend fun connectCredentials(username: String, password: String) = connectWith {
        require(acceptsPassword && username.trim().length in 1..320 && password.length in 1..2048)
        api.login(service, username.trim(), password)
    }

    private suspend fun connectWith(verify: suspend () -> TrackingSession) = guarded {
        mutableUi.value = mutableUi.value.copy(busy = true, failure = null)
        try {
            val verified = try {
                verify().validated()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                mutableUi.value = mutableUi.value.copy(failure = Failure.CONNECTION)
                return@guarded
            }
            try {
                credentials.write(Json.encodeToString(TrackingSession.serializer(), verified))
                session = verified
                accountEpoch++
                restored = true
                mutableUi.value = Ui(name = verified.username)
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
        try {
            credentials.clear()
            session = null
            accountEpoch++
            restored = true
            mutableUi.value = Ui()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            mutableUi.value = mutableUi.value.copy(failure = Failure.CREDENTIAL_STORE)
        }
    }

    private fun TrackingSession.validated(): TrackingSession {
        require(service == this@DesktopAniListAccount.service && userId.toIntOrNull()?.let { it > 0 } == true &&
            accessToken.isNotBlank() && username.isNotBlank())
        return this
    }

    private suspend fun guarded(action: suspend () -> Unit) =
        withContext(Dispatchers.IO) { gate.withLock { action() } }

    override fun close() = http.close()
}
