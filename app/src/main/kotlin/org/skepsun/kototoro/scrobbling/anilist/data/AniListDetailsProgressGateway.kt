package org.skepsun.kototoro.scrobbling.anilist.data

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.library.AniListAdvanceProposal
import org.skepsun.kototoro.core.library.AniListProgressBinding
import org.skepsun.kototoro.core.library.AniListProgressSync
import org.skepsun.kototoro.core.library.AniListSyncResult
import org.skepsun.kototoro.core.library.RoomAniListProgressStore
import org.skepsun.kototoro.core.network.BaseHttpClient
import org.skepsun.kototoro.core.network.createKtorOkHttpClient
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.scrobbling.common.data.ScrobblerStorage
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingEntity
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerType
import org.skepsun.kototoro.tracking.discovery.TrackingAccountApi
import org.skepsun.kototoro.tracking.discovery.TrackingSession

/** Serializes foreground sync and chapter-based AniList reports in this app process. */
@Singleton
class AniListDetailsProgressGateway @Inject constructor(
    @BaseHttpClient baseClient: OkHttpClient,
    @ScrobblerType(ScrobblerService.ANILIST) private val storage: ScrobblerStorage,
    @ScrobblerType(ScrobblerService.MAL) private val malStorage: ScrobblerStorage,
    @ScrobblerType(ScrobblerService.KITSU) private val kitsuStorage: ScrobblerStorage,
    @ScrobblerType(ScrobblerService.SHIKIMORI) private val shikimoriStorage: ScrobblerStorage,
    @ScrobblerType(ScrobblerService.BANGUMI) private val bangumiStorage: ScrobblerStorage,
    private val database: MangaDatabase,
    private val settings: AppSettings,
) {
    private val progressOperations = Mutex()

    private val api: TrackingAccountApi by lazy {
        // Use the captured token only. The legacy interceptor can replace the supplied Authorization
        // header with the current account's token and is deliberately not installed here.
        val client = baseClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            // A timed-out mutation must be checked on the next explicit sync, not replayed.
            .retryOnConnectionFailure(false)
            .build()
        TrackingAccountApi(createKtorOkHttpClient(client), emptyMap())
    }

    suspend fun supports(target: Target): Boolean {
        if (!settings.trackerTwoWayProgressEnabled) return false
        val account = account(target.service) ?: return false
        val store = store(target, account)
        return store.observe(binding(target, account, store.mappingScope)) != null
    }

    suspend fun importedCompletion(target: Target): Int? {
        if (!settings.trackerTwoWayProgressEnabled) return null
        val account = account(target.service) ?: return null
        val store = store(target, account)
        return store.importedCompletion(binding(target, account, store.mappingScope))
    }

    suspend fun sync(
        target: Target,
        proposal: AniListAdvanceProposal?,
        isCurrentTarget: () -> Boolean,
    ): AniListSyncResult = progressOperations.withLock {
        if (!settings.trackerTwoWayProgressEnabled) return@withLock AniListSyncResult.Stale
        val account = account(target.service) ?: return@withLock AniListSyncResult.Stale
        val store = store(target, account) { settings.trackerTwoWayProgressEnabled && isCurrentTarget() }
        val session = TrackingSession(target.service.id, account.token, userId = account.id.toString())
        val coordinator = AniListProgressSync(api, store)
        if (proposal == null) {
            coordinator.sync(binding(target, account, store.mappingScope), session)
        } else {
            coordinator.confirmAdvance(proposal, session)
        }
    }

    /** Must be called outside a Room write transaction; foreground sync also reads Room. */
    suspend fun reportChapterProgress(binding: ScrobblingEntity, progress: Int, video: Boolean = false) = progressOperations.withLock {
        val service = ScrobblerService.entries.firstOrNull { it.id == binding.scrobbler } ?: return@withLock
        val account = account(service) ?: return@withLock
        val mediaId = binding.targetId.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt() ?: return@withLock
        val dao = database.getScrobblingDao()
        suspend fun stillCurrent(): Boolean {
            if (account(service) != account) return false
            val current = dao.findByLocalManga(service.id, binding.mangaId) ?: return false
            return current.id == binding.id && current.targetId == binding.targetId &&
                // This cache may suppress duplicate reports, but can never authorize an upload.
                current.mediaType == binding.mediaType && current.chapter < progress && account(service) == account
        }
        val session = TrackingSession(service.id, account.token, userId = account.id.toString())
        val advanced = when (service) {
            ScrobblerService.MAL -> api.reportMalReaderProgress(session, mediaId, video, progress, ::stillCurrent)
            ScrobblerService.ANILIST -> api.reportAniListProgress(session, mediaId, binding.id, progress, ::stillCurrent)
            ScrobblerService.KITSU, ScrobblerService.SHIKIMORI ->
                api.reportCatalogTrackerChapter(session, mediaId, binding.id, video, progress, ::stillCurrent)
            else -> false
        }
        if (advanced && account(service) == account) {
            dao.advanceCachedChapter(service.id, binding.id, binding.mangaId, binding.targetId, binding.mediaType, progress)
        }
    }

    data class Target(
        val workId: Long, val mediaId: Int, val branch: String?,
        val service: ScrobblerService, val mediaKind: String,
    ) {
        val episodes: Boolean get() = mediaKind == "VIDEO"
    }

    private fun binding(target: Target, account: Account, mappingScope: String): AniListProgressBinding =
        AniListProgressBinding(target.workId, account.id, target.mediaId, mappingScope, target.service.id, target.mediaKind)

    private fun store(target: Target, expected: Account, isCurrentTarget: () -> Boolean = { true }): RoomAniListProgressStore =
        RoomAniListProgressStore(database, target.branch, episodes = target.episodes, service = target.service.id) {
            expected.id.takeIf { isCurrentTarget() && account(target.service) == expected }
        }

    private fun account(service: ScrobblerService = ScrobblerService.ANILIST): Account? {
        val selectedStorage = when (service) {
            ScrobblerService.ANILIST -> storage
            ScrobblerService.MAL -> malStorage
            ScrobblerService.KITSU -> kitsuStorage
            ScrobblerService.SHIKIMORI -> shikimoriStorage
            ScrobblerService.BANGUMI -> bangumiStorage
            else -> return null
        }
        val token = selectedStorage.accessToken?.takeUnless(String::isBlank) ?: return null
        val id = selectedStorage.user?.takeIf { it.service == service }?.id
            ?.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt() ?: return null
        return Account(id, token)
    }

    private class Account(val id: Int, val token: String) {
        override fun equals(other: Any?): Boolean = other is Account && id == other.id && token == other.token
        override fun hashCode(): Int = id
    }
}
