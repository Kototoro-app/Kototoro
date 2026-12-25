package org.skepsun.kototoro.scrobbling.comick.domain

import android.util.Log
import kotlinx.coroutines.CancellationException
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.model.ContentTypeFamily
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.scrobbling.comick.data.ComickRepository
import org.skepsun.kototoro.scrobbling.common.domain.Scrobbler
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerUser
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblingStatus
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ComickScrobbler @Inject constructor(
    private val repository: ComickRepository,
    db: MangaDatabase,
    factory: ContentRepository.Factory,
) : Scrobbler(db, ScrobblerService.COMICK, repository, factory) {
    override val preservesRemoteStateOnBinding = true
    override val supportsIntegerProgress = false
    override val isWriteEnabled: Boolean get() = repository.canWrite

    init {
        statuses[ScrobblingStatus.PLANNED] = "PLANNED"
        statuses[ScrobblingStatus.READING] = "READING"
        statuses[ScrobblingStatus.COMPLETED] = "COMPLETED"
        statuses[ScrobblingStatus.ON_HOLD] = "ON_HOLD"
        statuses[ScrobblingStatus.DROPPED] = "DROPPED"
    }

    override suspend fun findBindingCandidates(query: String, offset: Int, contentKind: ContentTypeFamily) =
        when (contentKind) {
            ContentTypeFamily.VIDEO -> repository.findContent(query, offset, true)
            ContentTypeFamily.MANGA -> repository.findContent(query, offset)
            else -> emptyList()
        }

    override suspend fun updateScrobblingInfo(mangaId: Long, rating: Float, status: ScrobblingStatus?, comment: String?) {
        if (!isWriteEnabled) return
        val entry = requireScrobblingEntity(mangaId)
        repository.updateRate(entry.id, mangaId, rating, statuses[status], comment)
    }

    suspend fun updateExplicit(mangaId: Long, targetId: Long, progress: String?, rating: Float?, status: ScrobblingStatus?) =
        repository.updateExplicit(mangaId, targetId, progress = progress, rating = rating, status = statuses[status])

    override suspend fun syncLibrary(): Int = repository.syncLibraryFromRemote()

    override suspend fun onAuthorized(user: ScrobblerUser) {
        // The account is already connected; a failed first import can be repeated from its library screen.
        try {
            syncLibrary()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("ComickScrobbler", "Initial library import failed: ${e.javaClass.simpleName}")
        }
    }
}
