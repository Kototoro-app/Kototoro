package org.skepsun.kototoro.migration

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.alternatives.domain.MigrateUseCase
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.db.entity.BatchCheckpointOutcome
import org.skepsun.kototoro.core.parser.ContentDataRepository
import org.skepsun.kototoro.history.data.HistoryDao
import org.skepsun.kototoro.migration.domain.MergeDuplicatesUseCase
import org.skepsun.kototoro.migration.domain.MergeDuplicateStep
import org.skepsun.kototoro.migration.domain.MigrationDataFlag
import org.skepsun.kototoro.migration.domain.MigrationMode
import org.skepsun.kototoro.migration.work.MigrationBatchItem
import org.skepsun.kototoro.migration.work.MigrationBatchKind
import org.skepsun.kototoro.migration.work.MigrationBatchRepository
import org.skepsun.kototoro.migration.work.MigrationBatchRunner
import org.skepsun.kototoro.migration.work.MigrationBatchRunResult
import org.skepsun.kototoro.migration.work.MigrationTarget
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import java.util.UUID

class MigrationBatchRunnerTest {

    private data class Source(override val name: String) : ContentSource {
        override val locale = "en"
        override val contentType = ContentType.MANGA
    }

    private val oldSource = Source("OLD")
    private val targetSource = Source("TARGET")
    private val batchId: UUID = UUID.randomUUID()

    private fun content(id: Long, source: ContentSource = oldSource): Content = Content(
        id = id,
        title = "Work $id",
        altTitles = emptySet(),
        url = "/${source.name}/$id",
        publicUrl = "https://fixture.invalid/${source.name}/$id",
        rating = 0f,
        contentRating = null,
        coverUrl = null,
        tags = emptySet(),
        state = null,
        authors = emptySet(),
        chapters = listOf(
            ContentChapter(id * 10, "Chapter 1", 1f, 0, "/${source.name}/$id/1", null, 0, null, source),
        ),
        source = source,
    )

    private fun migrateItem(id: String, origin: Content, target: Content) = MigrationBatchItem.Migrate(
        originId = origin.id,
        target = MigrationTarget(target),
    )

    private fun outcome(itemId: String, done: String = "0", error: String? = null) =
        BatchCheckpointOutcome(id = itemId, done = done, error = error)

    private class Harness(
        val batches: MigrationBatchRepository,
        val contentRepository: ContentDataRepository,
        val migrate: MigrateUseCase,
        val mergeDuplicates: MergeDuplicatesUseCase,
        val checkpoints: MutableList<Triple<String, Int?, String?>>,
        val runner: MigrationBatchRunner,
    )

    private fun harness(
        items: List<BatchCheckpointOutcome>,
        itemById: Map<String, MigrationBatchItem>,
        origins: Map<Long, Content>,
        targets: Map<Long, Content> = emptyMap(),
        merge: MergeDuplicatesUseCase? = null,
    ): Harness {
        val batches = mockk<MigrationBatchRepository>(relaxed = true)
        val contentRepository = mockk<ContentDataRepository>(relaxed = true)
        val migrate = mockk<MigrateUseCase>()
        val mergeDuplicates = merge ?: mockk<MergeDuplicatesUseCase>(relaxed = true)
        val checkpoints = mutableListOf<Triple<String, Int?, String?>>()
        coEvery { batches.outcomes(batchId) } returns items
        for ((id, item) in itemById) {
            coEvery { batches.loadItem(id) } returns item
        }
        coEvery { batches.checkpoint(any(), any(), any()) } coAnswers {
            checkpoints += Triple(firstArg(), secondArg(), thirdArg())
            Unit
        }
        coEvery { contentRepository.findContentById(any(), any()) } coAnswers {
            origins[firstArg<Long>()]
        }
        coEvery { contentRepository.resolveStoredContent(any()) } coAnswers {
            val resolved = firstArg<Content>()
            targets[resolved.id] ?: resolved
        }
        val runner = MigrationBatchRunner(batches, contentRepository, migrate, mergeDuplicates)
        return Harness(batches, contentRepository, migrate, mergeDuplicates, checkpoints, runner)
    }

    private suspend fun harnessSuccessMigrateImpl(
        harness: Harness,
        onMigrate: suspend (origin: Content, target: Content) -> Unit = { _, _ -> },
    ) {
        coEvery {
            harness.migrate.invoke(any(), any(), any(), any(), any(), any(), any(), any())
        } coAnswers {
            val origin = arg<Content>(0)
            val target = arg<Content>(1)
            val onLocalCommit = arg<(suspend () -> Unit)?>(6)
            onLocalCommit?.invoke()
            onMigrate(origin, target)
            target
        }
    }

    @Test
    fun `invalid and conflicting items are skipped while a valid item migrates`() = runBlocking {
        val missingOrigin = content(10)
        val conflictOriginA = content(11)
        val conflictOriginB = content(12)
        val conflictTarget = content(21, targetSource)
        val validOrigin = content(13)
        val validTarget = content(23, targetSource)
        val items = listOf(
            outcome("a/missing"),
            outcome("b/conflictA"),
            outcome("c/conflictB"),
            outcome("d/valid"),
        )
        val byId = mapOf(
            "a/missing" to migrateItem("a/missing", missingOrigin, content(20, targetSource)),
            "b/conflictA" to migrateItem("b/conflictA", conflictOriginA, conflictTarget),
            "c/conflictB" to migrateItem("c/conflictB", conflictOriginB, conflictTarget),
            "d/valid" to migrateItem("d/valid", validOrigin, validTarget),
        )
        val h = harness(
            items = items,
            itemById = byId,
            origins = mapOf(conflictOriginA.id to conflictOriginA, conflictOriginB.id to conflictOriginB, validOrigin.id to validOrigin),
        )
        harnessSuccessMigrateImpl(h)
        val progress = mutableListOf<Triple<Int, Int, Int>>()

        val result = h.runner.run(
            batchId, MigrationBatchKind.MIGRATION, MigrationMode.REPLACE, MigrationDataFlag.ALL,
            onStart = { d, f, t -> progress += Triple(d, f, t) },
            onProgress = { d, f, t -> progress += Triple(d, f, t) },
        )

        assertEquals(MigrationBatchRunResult(done = 1, failed = 3, total = 4), result)
        coVerify(exactly = 1) {
            h.migrate.invoke(match { it.id == validOrigin.id }, any(), any(), any(), any(), any(), any(), any())
        }
        coVerify(exactly = 0) {
            h.migrate.invoke(match { it.id != validOrigin.id }, any(), any(), any(), any(), any(), any(), any())
        }
        assertTrue(h.checkpoints.any { it.first == "a/missing" && it.second == null && it.third != null })
        assertTrue(h.checkpoints.any { it.first == "b/conflictA" && it.third != null })
        assertTrue(h.checkpoints.any { it.first == "c/conflictB" && it.third != null })
        assertEquals(listOf(Triple(0, 3, 4), Triple(1, 3, 4)), progress)
    }

    @Test
    fun `resume does not rerun completed items`() = runBlocking {
        val completedOrigin = content(30)
        val completedTarget = content(40, targetSource)
        val pendingOrigin = content(31)
        val pendingTarget = content(41, targetSource)
        val items = listOf(
            outcome("a/done", done = "-1"),
            outcome("b/pending"),
        )
        val byId = mapOf(
            "a/done" to migrateItem("a/done", completedOrigin, completedTarget),
            "b/pending" to migrateItem("b/pending", pendingOrigin, pendingTarget),
        )
        val h = harness(
            items = items,
            itemById = byId,
            origins = mapOf(completedOrigin.id to completedOrigin, pendingOrigin.id to pendingOrigin),
        )
        harnessSuccessMigrateImpl(h)

        val result = h.runner.run(batchId, MigrationBatchKind.MIGRATION, MigrationMode.REPLACE, MigrationDataFlag.ALL)

        assertEquals(MigrationBatchRunResult(done = 2, failed = 0, total = 2), result)
        coVerify(exactly = 1) {
            h.migrate.invoke(match { it.id == pendingOrigin.id }, any(), any(), any(), any(), any(), any(), any())
        }
        coVerify(exactly = 0) {
            h.migrate.invoke(match { it.id == completedOrigin.id }, any(), any(), any(), any(), any(), any(), any())
        }
        assertEquals(listOf(Triple("b/pending", -1, null)), h.checkpoints)
    }

    @Test
    fun `unreadable completed record blocks every pending item`() = runBlocking {
        val completedOrigin = content(50)
        val pendingOrigin = content(51)
        val pendingTarget = content(61, targetSource)
        val items = listOf(
            outcome("a/done", done = "-1"),
            outcome("b/pending"),
        )
        val byId = mapOf(
            "b/pending" to migrateItem("b/pending", pendingOrigin, pendingTarget),
        )
        val h = harness(
            items = items,
            itemById = byId,
            origins = mapOf(pendingOrigin.id to pendingOrigin),
        )
        coEvery { h.batches.loadItem("a/done") } throws IllegalStateException("corrupt record")
        harnessSuccessMigrateImpl(h)

        val result = h.runner.run(batchId, MigrationBatchKind.MIGRATION, MigrationMode.REPLACE, MigrationDataFlag.ALL)

        assertEquals(MigrationBatchRunResult(done = 1, failed = 1, total = 2), result)
        coVerify(exactly = 0) {
            h.migrate.invoke(any(), any(), any(), any(), any(), any(), any(), any())
        }
        assertTrue(
            h.checkpoints.single().let {
                it.first == "b/pending" && it.third?.startsWith("A completed migration item target could not be determined") == true
            },
        )
    }

    @Test
    fun `done failed and total counts separate completed warnings from failures`() = runBlocking {
        val completedOrigin = content(70)
        val completedTarget = content(80, targetSource)
        val failedEarlierOrigin = content(71)
        val failedEarlierTarget = content(81, targetSource)
        val warningOrigin = content(72)
        val warningTarget = content(82, targetSource)
        val successOrigin = content(73)
        val successTarget = content(83, targetSource)
        val failureOrigin = content(74)
        val failureTarget = content(84, targetSource)
        val invalidOrigin = content(75)
        val items = listOf(
            outcome("a/done", done = "-1"),
            outcome("b/earlier-failed", error = "old failure"),
            outcome("c/warning", done = "-1", error = "Follow-up update failed"),
            outcome("d/success"),
            outcome("e/failure"),
            outcome("f/invalid"),
        )
        val byId = mapOf(
            "a/done" to migrateItem("a/done", completedOrigin, completedTarget),
            "b/earlier-failed" to migrateItem("b/earlier-failed", failedEarlierOrigin, failedEarlierTarget),
            "c/warning" to migrateItem("c/warning", warningOrigin, warningTarget),
            "d/success" to migrateItem("d/success", successOrigin, successTarget),
            "e/failure" to migrateItem("e/failure", failureOrigin, failureTarget),
            "f/invalid" to migrateItem("f/invalid", invalidOrigin, content(85, targetSource)),
        )
        val h = harness(
            items = items,
            itemById = byId,
            origins = mapOf(
                completedOrigin.id to completedOrigin,
                failedEarlierOrigin.id to failedEarlierOrigin,
                warningOrigin.id to warningOrigin,
                successOrigin.id to successOrigin,
                failureOrigin.id to failureOrigin,
            ),
        )
        harnessSuccessMigrateImpl(h) { origin, _ ->
            if (origin.id == failureOrigin.id) error("boom")
        }
        val progress = mutableListOf<Triple<Int, Int, Int>>()

        val result = h.runner.run(
            batchId, MigrationBatchKind.MIGRATION, MigrationMode.REPLACE, MigrationDataFlag.ALL,
            onStart = { d, f, t -> progress += Triple(d, f, t) },
            onProgress = { d, f, t -> progress += Triple(d, f, t) },
        )

        assertEquals(MigrationBatchRunResult(done = 3, failed = 3, total = 6), result)
        assertEquals(listOf(Triple(2, 2, 6), Triple(3, 2, 6), Triple(3, 3, 6)), progress)
        assertTrue(h.checkpoints.any { it.first == "e/failure" && it.second == null && it.third == "boom" })
    }

    @Test
    fun `follow-up failure after a successful migration still counts as done`() = runBlocking {
        val origin = content(90)
        val target = content(91, targetSource)
        val h = harness(
            items = listOf(outcome("a/item")),
            itemById = mapOf("a/item" to migrateItem("a/item", origin, target)),
            origins = mapOf(origin.id to origin),
        )
        coEvery {
            h.migrate.invoke(any(), any(), any(), any(), any(), any(), any(), any())
        } coAnswers {
            arg<(suspend () -> Unit)?>(6)?.invoke()
            arg<(suspend (Throwable) -> Unit)?>(7)?.invoke(IllegalStateException("follow-up"))
            arg<Content>(1)
        }

        val result = h.runner.run(batchId, MigrationBatchKind.MIGRATION, MigrationMode.REPLACE, MigrationDataFlag.ALL)

        assertEquals(MigrationBatchRunResult(done = 1, failed = 0, total = 1), result)
        assertEquals(
            listOf(
                Triple("a/item", -1, null),
                Triple("a/item", -1, "Follow-up update failed"),
            ),
            h.checkpoints,
        )
    }

    @Test
    fun `duplicate merge continues remaining steps after one follow-up failure and warns only at completion`() = runBlocking {
        val keep = content(100, targetSource)
        val dup1 = content(101)
        val dup2 = content(102)
        val dup3 = content(103)
        val steps = listOf(
            MergeDuplicateStep(dup1.id, takeProgress = true),
            MergeDuplicateStep(dup2.id, takeProgress = false),
            MergeDuplicateStep(dup3.id, takeProgress = false),
        )
        val item = MigrationBatchItem.Merge(groupKey = "g", keepId = keep.id, steps = steps)
        val batches = mockk<MigrationBatchRepository>(relaxed = true)
        val contentRepository = mockk<ContentDataRepository>(relaxed = true)
        val migrate = mockk<MigrateUseCase>()
        val historyDao = mockk<HistoryDao>(relaxed = true)
        val database = mockk<MangaDatabase>(relaxed = true) {
            every { getHistoryDao() } returns historyDao
        }
        val checkpoints = mutableListOf<Triple<String, Int?, String?>>()
        val itemId = "a/merge"
        coEvery { batches.outcomes(batchId) } returns listOf(outcome(itemId))
        coEvery { batches.loadItem(itemId) } returns item
        coEvery { batches.checkpoint(any(), any(), any()) } coAnswers {
            checkpoints += Triple(firstArg(), secondArg(), thirdArg())
            Unit
        }
        coEvery { contentRepository.findContentById(keep.id, withChapters = true) } returns keep
        coEvery { contentRepository.findContentById(dup1.id, withChapters = true) } returns dup1
        coEvery { contentRepository.findContentById(dup2.id, withChapters = true) } returns dup2
        coEvery { contentRepository.findContentById(dup3.id, withChapters = true) } returns dup3
        coEvery {
            migrate.invoke(any(), any(), any(), any(), any(), any(), any(), any())
        } coAnswers {
            val duplicate = arg<Content>(0)
            arg<(suspend () -> Unit)?>(6)?.invoke()
            if (duplicate.id == dup1.id) {
                arg<(suspend (Throwable) -> Unit)?>(7)?.invoke(IllegalStateException("follow-up"))
            }
            arg<Content>(1)
        }
        val merge = MergeDuplicatesUseCase(database, contentRepository, migrate)
        val runner = MigrationBatchRunner(batches, contentRepository, migrate, merge)

        val result = runner.run(batchId, MigrationBatchKind.DUPLICATES, MigrationMode.REPLACE, MigrationDataFlag.ALL)

        assertEquals(MigrationBatchRunResult(done = 1, failed = 0, total = 1), result)
        coVerify(exactly = 1) { migrate.invoke(match { it.id == dup1.id }, any(), any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 1) { migrate.invoke(match { it.id == dup2.id }, any(), any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 1) { migrate.invoke(match { it.id == dup3.id }, any(), any(), any(), any(), any(), any(), any()) }
        assertEquals(
            listOf(
                Triple(itemId, 1, null),
                Triple(itemId, 2, null),
                Triple(itemId, -1, null),
                Triple(itemId, -1, "Follow-up update failed"),
            ),
            checkpoints,
        )
    }

    @Test
    fun `cancellation propagates and does not mark the unfinished item failed`() = runBlocking {
        val origin = content(110)
        val target = content(111, targetSource)
        val h = harness(
            items = listOf(outcome("a/item")),
            itemById = mapOf("a/item" to migrateItem("a/item", origin, target)),
            origins = mapOf(origin.id to origin),
        )
        coEvery {
            h.migrate.invoke(any(), any(), any(), any(), any(), any(), any(), any())
        } coAnswers {
            throw CancellationException("cancelled")
        }

        val failure = runCatching {
            h.runner.run(batchId, MigrationBatchKind.MIGRATION, MigrationMode.REPLACE, MigrationDataFlag.ALL)
        }.exceptionOrNull()

        assertTrue(failure is CancellationException)
        assertTrue(h.checkpoints.isEmpty())
    }
}
