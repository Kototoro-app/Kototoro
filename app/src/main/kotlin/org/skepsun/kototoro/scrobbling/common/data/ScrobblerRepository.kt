package org.skepsun.kototoro.scrobbling.common.data

import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerContent
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerContentInfo
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerUser

interface ScrobblerRepository {

    val oauthUrl: String

    val isAuthorized: Boolean

    val cachedUser: ScrobblerUser?

    suspend fun authorize(code: String?)

    suspend fun loadUser(): ScrobblerUser

    fun logout()

    suspend fun disconnect() = logout()

    suspend fun unregister(mangaId: Long)

    suspend fun findContent(query: String, offset: Int, isAnime: Boolean = false): List<ScrobblerContent>

    suspend fun getContentInfo(id: Long): ScrobblerContentInfo

    suspend fun createRate(mangaId: Long, content: ScrobblerContent)

    /** Chapter-derived reports are distinct from explicitly setting a tracker count. */
    suspend fun reportChapterProgress(entry: ScrobblingEntity, chapter: Int) = updateRate(entry.id, entry.mangaId, chapter)

    suspend fun updateRate(rateId: Int, mangaId: Long, chapter: Int)

    suspend fun updateRate(rateId: Int, mangaId: Long, rating: Float, status: String?, comment: String?)
}
