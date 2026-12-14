package org.skepsun.kototoro.scrobbling.anilist.domain

import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.model.ContentTypeFamily
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.scrobbling.anilist.data.AniListRepository
import org.skepsun.kototoro.scrobbling.common.domain.Scrobbler
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerContent
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerUser
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblingStatus
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AniListScrobbler @Inject constructor(
    private val repository: AniListRepository,
    db: MangaDatabase,
    mangaRepositoryFactory: ContentRepository.Factory,
) : Scrobbler(db, ScrobblerService.ANILIST, repository, mangaRepositoryFactory) {

    init {
        statuses[ScrobblingStatus.PLANNED] = "PLANNING"
        statuses[ScrobblingStatus.READING] = "CURRENT"
        statuses[ScrobblingStatus.RE_READING] = "REPEATING"
        statuses[ScrobblingStatus.COMPLETED] = "COMPLETED"
        statuses[ScrobblingStatus.ON_HOLD] = "PAUSED"
        statuses[ScrobblingStatus.DROPPED] = "DROPPED"
    }

    override suspend fun findBindingCandidates(
        query: String,
        offset: Int,
        contentKind: ContentTypeFamily,
    ): List<ScrobblerContent> = if (contentKind == ContentTypeFamily.NOVEL) {
        repository.searchMedia(query = query, offset = offset, mediaType = "MANGA", formats = listOf("NOVEL"))
    } else {
        super.findBindingCandidates(query, offset, contentKind)
    }

    override suspend fun updateScrobblingInfo(
        mangaId: Long,
        rating: Float,
        status: ScrobblingStatus?,
        comment: String?,
    ) {
        val entity = requireScrobblingEntity(mangaId)
        repository.updateRate(
            rateId = entity.id,
            mangaId = entity.mangaId,
            rating = rating,
            status = statuses[status],
            comment = comment,
        )
    }

    override suspend fun onAuthorized(user: ScrobblerUser) {
        repository.syncLibraryFromRemote()
    }

    override suspend fun syncLibrary(): Int {
        return repository.syncLibraryFromRemote()
    }
}
