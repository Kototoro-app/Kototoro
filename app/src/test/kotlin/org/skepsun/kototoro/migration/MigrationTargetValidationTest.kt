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
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.alternatives.domain.MigrateUseCase
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.core.parser.ContentRepository
import org.skepsun.kototoro.migration.domain.MigrationTargetValidation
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
    fun actualUseCaseRejectsEmptyFetchedTargetBeforeAnyDatabaseMutation() {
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
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { migrate(old, selection, onLocalCommit = { committed = true }) }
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

    @Test
    fun mixedBatchRejectsOnlyInvalidAndConflictingItems() {
        val valid = work(1, Source("SV", ContentType.MANGA))
        val validTarget = work(10, Source("TV", ContentType.MANGA))
        val duplicateOriginA = work(2, Source("SA", ContentType.MANGA))
        val duplicateOriginB = work(3, Source("SB", ContentType.MANGA))
        val sharedTarget = work(20, Source("ST", ContentType.MANGA))
        val chainTarget = work(4, Source("SC", ContentType.MANGA))
        val chainOrigin = work(5, Source("SD", ContentType.MANGA))
        val chainValidTarget = work(30, Source("TD", ContentType.MANGA))
        val completedOrigin = work(6, Source("SE", ContentType.MANGA))
        val completedTarget = work(40, Source("TE", ContentType.MANGA))
        val sameSourceOrigin = work(7, Source("SF", ContentType.MANGA))
        val sameSourceTarget = work(50, Source("SF", ContentType.MANGA))

        val validation = MigrationTargetValidation.validateBatch(
            candidates = listOf(
                MigrationTargetValidation.MigrationBatchCandidate("valid", valid, validTarget),
                MigrationTargetValidation.MigrationBatchCandidate("dup-a", duplicateOriginA, sharedTarget),
                MigrationTargetValidation.MigrationBatchCandidate("dup-b", duplicateOriginB, sharedTarget),
                MigrationTargetValidation.MigrationBatchCandidate("chain", chainTarget, chainOrigin),
                MigrationTargetValidation.MigrationBatchCandidate("chain-origin", chainOrigin, chainValidTarget),
                MigrationTargetValidation.MigrationBatchCandidate("completed", completedOrigin, completedTarget),
                MigrationTargetValidation.MigrationBatchCandidate("same-source", sameSourceOrigin, sameSourceTarget),
                MigrationTargetValidation.MigrationBatchCandidate(
                    "missing", null, work(60, Source("SM", ContentType.MANGA)),
                    failure = "The original work is no longer in the library",
                ),
            ),
            completedTargets = listOf(completedTarget),
        )
        assertEquals(setOf("valid", "chain-origin"), validation.accepted.map { it.id }.toSet())
        assertEquals(
            setOf("dup-a", "dup-b", "chain", "completed", "same-source", "missing"),
            validation.failures.keys,
        )
        assertTrue(validation.failures.getValue("dup-a").contains("same migration target"))
        assertTrue(validation.failures.getValue("dup-b").contains("same migration target"))
        assertTrue(validation.failures.getValue("chain").contains("another original work"))
        assertTrue(validation.failures.getValue("completed").contains("completed item"))
        assertTrue(validation.failures.getValue("same-source").contains("another source"))
        assertEquals("The original work is no longer in the library", validation.failures["missing"])
    }

    @Test
    fun multipleOriginsTargetingOneWorkAllFail() {
        val first = work(1, Source("A", ContentType.MANGA))
        val second = work(2, Source("B", ContentType.MANGA))
        val shared = work(10, Source("T", ContentType.MANGA))
        val validation = MigrationTargetValidation.validateBatch(
            listOf(
                MigrationTargetValidation.MigrationBatchCandidate("first", first, shared),
                MigrationTargetValidation.MigrationBatchCandidate("second", second, shared.copy(id = -99)),
            ),
        )
        assertTrue(validation.accepted.isEmpty())
        assertEquals(setOf("first", "second"), validation.failures.keys)
    }

    @Test
    fun targetAlreadyUsedByCompletedItemOnlyFailsThatItem() {
        val used = work(10, Source("T", ContentType.MANGA))
        val conflict = MigrationTargetValidation.MigrationBatchCandidate(
            "conflict", work(1, Source("A", ContentType.MANGA)), used.copy(id = -99),
        )
        val valid = MigrationTargetValidation.MigrationBatchCandidate(
            "valid", work(2, Source("B", ContentType.MANGA)), work(20, Source("U", ContentType.MANGA)),
        )
        val validation = MigrationTargetValidation.validateBatch(
            listOf(conflict, valid),
            completedTargets = listOf(used),
        )
        assertEquals(listOf("valid"), validation.accepted.map { it.id })
        assertEquals(setOf("conflict"), validation.failures.keys)
    }

    @Test
    fun undeterminedCompletedTargetRejectsAllPendingAndKeepsOwnErrors() {
        val valid = MigrationTargetValidation.MigrationBatchCandidate(
            "valid", work(1, Source("A", ContentType.MANGA)), work(10, Source("T", ContentType.MANGA)),
        )
        val ownFailure = MigrationTargetValidation.MigrationBatchCandidate(
            "own-error", work(2, Source("B", ContentType.MANGA)), work(20, Source("U", ContentType.MANGA)),
            failure = "The original work changed after this migration was queued",
        )
        val sameSource = MigrationTargetValidation.MigrationBatchCandidate(
            "same-source", work(3, Source("C", ContentType.MANGA)), work(30, Source("C", ContentType.MANGA)),
        )
        val validation = MigrationTargetValidation.validateBatch(
            candidates = listOf(valid, ownFailure, sameSource),
            completedTargetFailure = "A completed migration item target could not be determined: boom",
        )
        assertTrue(validation.accepted.isEmpty())
        assertEquals(setOf("valid", "own-error", "same-source"), validation.failures.keys)
        assertEquals(
            "A completed migration item target could not be determined: boom",
            validation.failures["valid"],
        )
        assertEquals(
            "The original work changed after this migration was queued",
            validation.failures["own-error"],
        )
        assertTrue(validation.failures.getValue("same-source").contains("another source"))
    }
}
