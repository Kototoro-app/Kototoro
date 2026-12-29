package org.skepsun.kototoro.sourcescore.data

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.MangaDatabase

class SourceScoreDaoTest {

    private val db = Room.inMemoryDatabaseBuilder<MangaDatabase>()
        .setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()

    @AfterEach
    fun close() = db.close()

    private fun probe(day: Long, source: String = "A", ok: Int = 1, histogram: String = "1,0,2") =
        SourceProbeEntity(day, source, "manga", "details", false, ok, 2, 1, 3, histogram)

    @Test
    fun `day buckets add up, also when written at once`() = runBlocking {
        val dao = db.getSourceProbeDao()
        dao.accumulate(listOf(probe(5), probe(5).copy(isAdult = true), probe(6), probe(5, "B")))
        assertEquals(SourceProbeEntity(5, "A", "manga", "details", true, 2, 4, 2, 6, "2,0,4"), dao.find(5, "A", "manga", "details"))
        assertEquals(3, dao.findSince(5).size)

        List(20) { async(Dispatchers.IO) { dao.accumulate(listOf(probe(9))) } }.awaitAll()
        assertEquals(20, dao.find(9, "A", "manga", "details")!!.ok)
        assertEquals("20,0,40", dao.find(9, "A", "manga", "details")!!.latencyHistogram)

        dao.deleteBefore(6)
        assertEquals(listOf(6L, 9L), dao.findSince(0).map { it.day })
        dao.clear()
        assertEquals(emptyList<SourceProbeEntity>(), dao.findSince(0))
    }

    @Test
    fun `a snapshot replaces the previous one whole`() = runBlocking {
        val dao = db.getSourceScoreDao()
        val row = SourceScoreEntity("A", "manga", "CN", 0.8, 0.4, 12.0, null, 0.1, 100)
        dao.replaceAll(listOf(row, row.copy(medium = "video", p50Millis = 900)))
        assertEquals(2, dao.count())
        dao.replaceAll(listOf(row.copy(source = "B")))
        assertEquals(listOf(row.copy(source = "B")), dao.findAll())
        dao.replaceAll(emptyList())
        assertEquals(0, dao.count())
    }
}
