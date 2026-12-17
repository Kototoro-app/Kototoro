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
    private val database: MangaDatabase,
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
        val account = account() ?: return false
        val store = store(target, account)
        return store.observe(binding(target, account, store.mappingScope)) != null
    }

    suspend fun importedCompletion(target: Target): Int? {
        val account = account() ?: return null
        val store = store(target, account)
        return store.importedCompletion(binding(target, account, store.mappingScope))
    }

    suspend fun sync(
        target: Target,
        proposal: AniListAdvanceProposal?,
        isCurrentTarget: () -> Boolean,
    ): AniListSyncResult = progressOperations.withLock {
        val account = account() ?: return@withLock AniListSyncResult.Stale
        val store = store(target, account, isCurrentTarget)
        val session = TrackingSession(ScrobblerService.ANILIST.id, account.token, userId = account.id.toString())
        val coordinator = AniListProgressSync(api, store)
        if (proposal == null) {
            coordinator.sync(binding(target, account, store.mappingScope), session)
        } else {
            coordinator.confirmAdvance(proposal, session)
        }
    }

    /** Must be called outside a Room write transaction; foreground sync also reads Room. */
    suspend fun reportChapterProgress(binding: ScrobblingEntity, progress: Int) = progressOperations.withLock {
        val account = account() ?: return@withLock
        val mediaId = binding.targetId.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt() ?: return@withLock
        val dao = database.getScrobblingDao()
        val service = ScrobblerService.ANILIST.id
        suspend fun stillCurrent(): Boolean {
            if (account() != account) return false
            val current = dao.findByLocalManga(service, binding.mangaId) ?: return false
            return current.id == binding.id && current.targetId == binding.targetId &&
                // This cache may suppress duplicate reports, but can never authorize an upload.
                current.mediaType == binding.mediaType && current.chapter < progress && account() == account
        }
        val session = TrackingSession(service, account.token, userId = account.id.toString())
        if (api.reportAniListProgress(session, mediaId, binding.id, progress, ::stillCurrent) && account() == account) {
            dao.advanceCachedChapter(service, binding.id, binding.mangaId, binding.targetId, binding.mediaType, progress)
        }
    }

    data class Target(val workId: Long, val mediaId: Int, val branch: String?, val episodes: Boolean = false)

    private fun binding(target: Target, account: Account, mappingScope: String): AniListProgressBinding =
        AniListProgressBinding(target.workId, account.id, target.mediaId, mappingScope)

    private fun store(target: Target, expected: Account, isCurrentTarget: () -> Boolean = { true }): RoomAniListProgressStore =
        RoomAniListProgressStore(database, target.branch, episodes = target.episodes) {
            expected.id.takeIf { isCurrentTarget() && account() == expected }
        }

    private fun account(): Account? {
        val token = storage.accessToken?.takeUnless(String::isBlank) ?: return null
        val id = storage.user?.takeIf { it.service == ScrobblerService.ANILIST }?.id
            ?.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt() ?: return null
        return Account(id, token)
    }

    private class Account(val id: Int, val token: String) {
        override fun equals(other: Any?): Boolean = other is Account && id == other.id && token == other.token
        override fun hashCode(): Int = id
    }
}
