package org.skepsun.kototoro.scrobbling.common.domain

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Job
import org.skepsun.kototoro.scrobbling.common.data.ProgressBinding
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingDao
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingEntity
import org.skepsun.kototoro.scrobbling.common.data.progressTarget

/** Keeps rows under the key of the real table, for tests of the code that saves links. The DAO itself is tested with Room. */
internal class ScrobblingTable(vararg links: ScrobblingEntity) {
    private val table = LinkedHashMap<List<Any>, ScrobblingEntity>()
    private val revisions = HashMap<Long, Job>()
    val rows get() = table.values.toList()

    val dao = mockk<ScrobblingDao>(relaxed = true) {
        coEvery { findByLocalMangaIds(any(), any()) } answers { linkedTo(firstArg(), secondArg<List<Long>>().single()) }
        coEvery { findByLocalManga(any(), any()) } answers { linkedTo(firstArg(), secondArg()).lastOrNull() }
        coEvery { findAllByTargetId(any(), any()) } answers {
            rows.filter { it.scrobbler == firstArg<Int>() && it.targetId == secondArg<Long>() }
        }
        coEvery { findAllByScrobbler(any()) } answers { rows.filter { it.scrobbler == firstArg<Int>() } }
        coEvery { upsert(any()) } answers { put(firstArg()) }
        coEvery { delete(any()) } answers { table.remove(firstArg<ScrobblingEntity>().key()) }
        coEvery { deleteByScrobbler(any()) } answers { table.values.removeIf { it.scrobbler == firstArg<Int>() } }
        coEvery { bind(any()) } coAnswers { callOriginal() }
        coEvery { saveEntry(any()) } coAnswers { callOriginal() }
        coEvery { progressBindings(any()) } answers {
            val work = firstArg<Long>()
            rows.filter { it.mangaId == work }.groupBy { it.scrobbler }.values
                .filter { copies -> copies.distinctBy { it.targetId }.size == 1 }
                .map { ProgressBinding(it.last().progressTarget(), revisions.getOrPut(work) { Job() }) }
        }
        coEvery { updateCachedChapter(any(), any(), any(), any()) } answers {
            val row = table.getValue(firstArg<ScrobblingEntity>().key())
            table[row.key()] = row.copy(chapter = secondArg(), status = thirdArg<String?>() ?: row.status)
            if (arg<Job?>(3) == null) revisions.remove(row.mangaId)?.cancel()
            true
        }
    }

    init {
        links.forEach(::put)
    }

    fun put(row: ScrobblingEntity) {
        table[row.key()] = row
        revisions.remove(row.mangaId)?.cancel()
    }

    fun linkedTo(service: Int, work: Long) = rows.filter { it.scrobbler == service && it.mangaId == work }

    private fun ScrobblingEntity.key() = listOf<Any>(scrobbler, id, mangaId, mediaType)
}
