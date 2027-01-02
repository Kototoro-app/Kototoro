package org.skepsun.kototoro.scrobbling.common.domain

import android.content.Context
import android.content.SharedPreferences
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.model.TestContentSource
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.scrobbling.common.data.ConfirmedProgress
import org.skepsun.kototoro.scrobbling.common.data.ProgressBinding
import org.skepsun.kototoro.scrobbling.common.data.ReaderProgress
import org.skepsun.kototoro.scrobbling.common.data.ScrobblerStorage
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingDao
import org.skepsun.kototoro.scrobbling.common.data.ScrobblingEntity
import org.skepsun.kototoro.scrobbling.common.data.progressTarget
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerUser

@OptIn(ExperimentalCoroutinesApi::class)
class ReadingProgressReporterTest {
    private val dao = mockk<ScrobblingDao>(relaxed = true)
    private val db = mockk<MangaDatabase> { every { getScrobblingDao() } returns dao }
    private val links = mutableMapOf<Pair<Int, Long>, ProgressBinding>()
    private val manga = Content(
        id = 1, title = "Fixture", altTitles = emptySet(), url = "/work", publicUrl = "",
        rating = 0f, contentRating = null, coverUrl = null, tags = emptySet(), state = null,
        authors = emptySet(), source = TestContentSource,
        chapters = (1L..8L).map { ContentChapter(it, null, it.toFloat(), 0, "/$it", null, 0, null, TestContentSource) },
    )

    init {
        coEvery { dao.progressBindings(any()) } answers {
            links.values.filter { it.entry.mangaId == firstArg<Long>() }
        }
        coEvery { dao.findByLocalManga(any(), any()) } answers {
            links[firstArg<Int>() to secondArg<Long>()]?.entry?.let {
                ScrobblingEntity(it.scrobbler, it.id, it.mangaId, it.targetId, it.status, it.chapter, null, 0f)
            }
        }
    }

    private fun link(service: ScrobblerService, work: Long = 1, target: Long = 70) {
        val entry = ScrobblingEntity(service.id, 10, work, target, "reading", 0, null, 0f)
        links.put(service.id to work, ProgressBinding(entry.progressTarget(), Job()))?.revision?.cancel()
    }

    private suspend fun ReadingProgressReporter.save(chapter: Long, work: Long = 1) {
        report(snapshot(db, work), manga, chapter)
    }

    @Test
    fun `logout switch relogin token rotation and same-id rebind invalidate queued saves`() = runTest {
        val service = ScrobblerService.BANGUMI
        val storage = trackerStorage(service)
        val sent = mutableListOf<Int>()
        val tracker = ReaderProgress(db, storage, service) {
            sent += it.chapter
            ConfirmedProgress(it.chapter)
        }
        val reporter = ReadingProgressReporter(listOf(tracker), backgroundScope)
        link(service)
        reporter.save(1)
        storage.clear()
        reporter.save(2)
        storage.login(service)
        reporter.save(3)
        storage.user = ScrobblerUser(2, "Other", null, service)
        runCurrent()
        reporter.save(4)
        storage.accessToken = "rotated"
        runCurrent()
        reporter.save(5)
        link(service)
        runCurrent()
        reporter.save(6)
        link(service, target = 71)
        runCurrent()
        reporter.save(7)
        runCurrent()
        assertEquals(listOf(7), sent)
        coVerify(exactly = 1) { dao.updateCachedChapter(match { it.targetId == 71L }, 7, null, any()) }
    }

    @Test
    fun `refresh cannot restore a previous session even when the same account signs in again`() {
        val service = ScrobblerService.BANGUMI
        val storage = trackerStorage(service)
        val first = storage.reportSession(service)!!
        storage.replaceTokens(first.generation, "rotated", "next", isRefresh = true)
        assertTrue(!first.generation.isActive)
        val refreshed = storage.reportSession(service)!!
        assertEquals("rotated", refreshed.token)
        storage.clear()
        storage.login(service)
        assertThrows(IllegalStateException::class.java) {
            storage.replaceTokens(refreshed.generation, "late", "old", isRefresh = true)
        }
        assertEquals("fixture", storage.accessToken)
    }

    @Test
    fun `a stale in-flight report is cancelled and cannot confirm against a new session`() = runTest {
        val service = ScrobblerService.ANILIST
        val storage = trackerStorage(service)
        val cancelled = CompletableDeferred<Unit>()
        val tracker = ReaderProgress(db, storage, service) {
            if (it.chapter == 1) try {
                awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
            ConfirmedProgress(it.chapter)
        }
        link(service)
        val reporter = ReadingProgressReporter(listOf(tracker), backgroundScope)
        reporter.save(1)
        runCurrent()
        reporter.save(2)
        storage.clear()
        storage.login(service)
        runCurrent()
        assertTrue(cancelled.isCompleted)
        reporter.save(3)
        runCurrent()
        coVerify(exactly = 1) { dao.updateCachedChapter(any(), 3, null, any()) }
        coVerify(exactly = 0) { dao.updateCachedChapter(any(), less(3), null, any()) }
    }

    @Test
    fun `independent workers keep the highest pending count and recover after timeout and failure`() = runTest {
        val attempts = mutableListOf<Int>()
        val successes = mutableListOf<Int>()
        fun tracker(service: ScrobblerService, onSend: suspend (Int) -> Unit): ReaderProgress {
            link(service)
            return ReaderProgress(db, trackerStorage(service), service) {
                onSend(it.chapter)
                ConfirmedProgress(it.chapter)
            }
        }
        val slow = tracker(ScrobblerService.KITSU) {
            attempts += it
            if (it == 1) awaitCancellation()
            if (it == 4) error("offline")
        }
        val fast = tracker(ScrobblerService.MAL) { successes += it }
        val reporter = ReadingProgressReporter(listOf(slow, fast), backgroundScope)
        reporter.save(1)
        runCurrent()
        for (chapter in listOf(2L, 4L, 3L, 4L)) reporter.save(chapter)
        runCurrent()
        assertEquals(listOf(1, 4), successes)
        assertEquals(listOf(1), attempts)
        advanceTimeBy(30_001)
        reporter.save(5)
        runCurrent()
        assertEquals(listOf(1, 4, 5), attempts)
        backgroundScope.cancel()
        reporter.save(6)
        runCurrent()
        assertEquals(listOf(1, 4, 5), successes)
    }

    @Test
    fun `a queued Simkl episode remains valid when another episode advanced the same revision`() = runTest {
        val service = ScrobblerService.SIMKL
        link(service)
        val episodes = mutableListOf<Int>()
        val tracker = ReaderProgress(db, trackerStorage(service), service) {
            episodes += it.chapter
            ConfirmedProgress(it.chapter)
        }
        val reporter = ReadingProgressReporter(listOf(tracker), backgroundScope)
        reporter.save(4)
        reporter.save(3)
        coEvery { dao.findByLocalManga(service.id, 1) } answers {
            ScrobblingEntity(service.id, 10, 1, 70, "reading", if (episodes.isEmpty()) 0 else 4, null, 0f)
        }
        runCurrent()
        assertEquals(listOf(4, 3), episodes)
        coVerify(exactly = 0) { dao.updateCachedChapter(any(), 3, any(), any()) }
    }

    @Test
    fun `repeated page saves do not walk the chapter catalog again or block behind a report`() = runTest {
        var reads = 0
        val catalog = object : AbstractList<ContentChapter>() {
            override val size = 2_000
            override fun get(index: Int): ContentChapter {
                reads++
                val n = index + 1
                return ContentChapter(n.toLong(), null, n.toFloat(), 0, "/$n", null, 0, null, TestContentSource)
            }
        }
        val service = ScrobblerService.BANGUMI
        link(service)
        val sent = mutableListOf<Int>()
        val tracker = ReaderProgress(db, trackerStorage(service), service) {
            sent += it.chapter
            awaitCancellation()
        }
        val reporter = ReadingProgressReporter(listOf(tracker), backgroundScope)
        val content = manga.copy(chapters = catalog)
        reporter.report(reporter.snapshot(db, 1), content, 2_000)
        runCurrent()
        val firstReads = reads
        repeat(100) { reporter.report(reporter.snapshot(db, 1), content, 2_000) }
        assertEquals(firstReads, reads)
        assertEquals(listOf(2_000), sent)
    }

    @Test
    fun `queue pressure retains the last 64 distinct works and individual Simkl episodes`() = runTest {
        val service = ScrobblerService.SIMKL
        val sent = mutableListOf<Pair<Long, Int>>()
        val tracker = ReaderProgress(db, trackerStorage(service), service) {
            sent += it.entry.mangaId to it.chapter
            ConfirmedProgress(it.chapter)
        }
        val reporter = ReadingProgressReporter(listOf(tracker), backgroundScope)
        for (work in 1L..80L) {
            link(service, work)
            reporter.save(1, work)
        }
        reporter.save(2, 80)
        reporter.save(2, 80)
        runCurrent()
        assertEquals((18L..80L).map { it to 1 } + (80L to 2), sent)
    }
}

internal fun ScrobblerStorage.login(service: ScrobblerService) {
    accessToken = "fixture"
    user = ScrobblerUser(1, "Fixture", null, service)
}

internal fun trackerStorage(service: ScrobblerService): ScrobblerStorage {
    val values = mutableMapOf<String, String?>()
    val editor = mockk<SharedPreferences.Editor>(relaxed = true)
    every { editor.putString(any(), any()) } answers {
        values[firstArg()] = secondArg()
        editor
    }
    every { editor.clear() } answers {
        values.clear()
        editor
    }
    val prefs = mockk<SharedPreferences> {
        every { edit() } returns editor
        every { getString(any(), any()) } answers { values[firstArg()] }
    }
    val context = mockk<Context> { every { getSharedPreferences(any(), any()) } returns prefs }
    return ScrobblerStorage(context, service).apply { login(service) }
}
