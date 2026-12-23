package org.skepsun.kototoro.migration

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.alternatives.domain.MigrateUseCase
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.migration.domain.MigrationTargetValidation
import kotlin.test.assertFailsWith
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType

class MigrationTargetValidationTest {
    private data class Source(override val name: String, override val contentType: ContentType) : ContentSource {
        override val locale = "en"
    }

    private val old = work(1, Source("OLD", ContentType.MANGA))
    private val target = work(2, Source("NEW", ContentType.MANHWA))

    private fun work(id: Long, source: ContentSource): Content = Content(
        id = id, title = "Title", altTitles = emptySet(), url = "/$id", publicUrl = "https://fixture.invalid/$id",
        rating = -1f, contentRating = null, coverUrl = null, tags = emptySet(), state = null,
        authors = emptySet(), chapters = listOf(ContentChapter(
            id * 10, "Chapter 1", 1f, 0, "/$id/1", null, 0, null, source,
        )), source = source,
    )

    @Test
    fun validFamiliesAndUnknownTypeRemainCompatible() {
        MigrationTargetValidation.requireSelection(old, target)
        MigrationTargetValidation.requireSelection(old.copy(source = Source("OLD", ContentType.OTHER)), target)
        MigrationTargetValidation.requireTarget(target)
    }

    @Test
    fun sameSourceAndWrongKnownTypeAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            MigrationTargetValidation.requireSelection(old, work(2, old.source))
        }
        assertThrows(IllegalArgumentException::class.java) {
            MigrationTargetValidation.requireSelection(old, work(2, Source("NEW", ContentType.VIDEO)))
        }
    }

    @Test
    fun canonicalIdNeedsSameRemoteIdentity() {
        assertTrue(MigrationTargetValidation.isSameWork(target, target.copy(id = -99), allowCanonicalId = true))
        assertFalse(MigrationTargetValidation.isSameWork(target, target.copy(id = -99)))
        assertFalse(MigrationTargetValidation.isSameWork(target, work(3, target.source), allowCanonicalId = true))
        assertFalse(MigrationTargetValidation.isSameWork(target, target.copy(source = old.source), allowCanonicalId = true))
        assertFalse(MigrationTargetValidation.isSameWork(target, target.copy(url = "/wrong", publicUrl = "/wrong")))
    }

    @Test
    fun emptyOrWrongSourceChaptersAreRejected() {
        for (bad in listOf(
            target.copy(chapters = null),
            target.copy(chapters = emptyList()),
            target.copy(chapters = listOf(target.chapters!!.single().copy(source = old.source))),
            target.copy(chapters = target.chapters!! + target.chapters!!),
        )) {
            assertThrows(IllegalArgumentException::class.java) { MigrationTargetValidation.requireTarget(bad) }
        }
    }

    @Test
    fun rejectedOrIncompleteSnapshotCannotBeReportedAsPersisted() {
        val different = target.copy(chapters = listOf(target.chapters!!.single().copy(id = 999)))
        assertThrows(IllegalArgumentException::class.java) {
            MigrationTargetValidation.requirePersistedTarget(target, different)
        }
        MigrationTargetValidation.requirePersistedTarget(target, target.copy(id = -99))
    }

    @Test
    fun actualUseCaseRejectsEmptyFetchedTargetBeforeAnyDatabaseMutation() = runBlocking {
        val factory = mockk<ContentRepository.Factory>()
        val storage = mockk<ContentDataRepository>()
        val database = mockk<MangaDatabase>()
        val repo = mockk<ContentRepository>()
        val selection = target.copy(chapters = null)
        coEvery { storage.findContentById(old.id, true) } returns old
        every { factory.create(target.source) } returns repo
        coEvery { repo.getDetails(selection) } returns target.copy(chapters = emptyList())
        val migrate = MigrateUseCase(factory, storage, database, mockk(), emptySet())
        var committed = false
        assertFailsWith<IllegalArgumentException> {
            migrate(old, selection, onLocalCommit = { committed = true })
        }
        assertFalse(committed)
        verify(exactly = 0) { database.getMigrationDao() }
        coVerify(exactly = 0) { storage.storeContentAndReturn(any(), any()) }
    }

    @Test
    fun ordinaryBatchRejectsChainAndConvergenceBeforeAnyWrite() {
        val other = work(3, Source("OTHER", ContentType.COMICS))
        assertThrows(IllegalArgumentException::class.java) {
            MigrationTargetValidation.requireDistinctBatch(listOf(old to target, target to other))
        }
        assertThrows(IllegalArgumentException::class.java) {
            MigrationTargetValidation.requireDistinctBatch(listOf(old to target, other to target.copy(id = -99)))
        }
        MigrationTargetValidation.requireDistinctBatch(listOf(old to target, other to work(4, target.source)))
    }
}
