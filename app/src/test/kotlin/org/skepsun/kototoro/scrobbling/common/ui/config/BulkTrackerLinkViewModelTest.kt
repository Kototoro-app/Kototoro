package org.skepsun.kototoro.scrobbling.common.ui.config

import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.entity.TrackingSiteItemEntity
import org.skepsun.kototoro.core.library.CatalogueFavourite
import org.skepsun.kototoro.core.library.FavouriteCandidate
import org.skepsun.kototoro.core.library.FavouritePreview
import org.skepsun.kototoro.core.library.FavouriteSearchProgress
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import java.util.concurrent.Executors
import kotlin.reflect.KClass

@OptIn(ExperimentalCoroutinesApi::class)
class BulkTrackerLinkViewModelTest {
    private val catalog = mockk<BulkTrackerCatalogLinker>()
    private val site = ScrobblerService.ANILIST
    private val ids = setOf(3L, 5L)
    private val models = mutableListOf<BulkTrackerLinkViewModel>()

    // One thread, as in the app: a published state is only observed after the job that set it has moved on.
    private lateinit var main: ExecutorCoroutineDispatcher

    @BeforeEach
    fun setUp() {
        main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(main)
    }

    @AfterEach
    fun tearDown() {
        // A cancelled search still returns from Dispatchers.IO to Main. Wait for it before Main is reset,
        // otherwise its failure is reported by whichever runTest comes next in this JVM.
        // A scope that does not stop in time fails the test, but must not keep Main set for the next one.
        try {
            val scopes = models.map { it.viewModelScope.coroutineContext.job }
            scopes.forEach { it.cancel() }
            runBlocking { withTimeout(5000) { scopes.joinAll() } }
        } finally {
            try {
                Dispatchers.resetMain()
            } finally {
                main.close()
            }
        }
    }

    @Test
    fun secondSiteReportsItsOwnProgressAndCancelIgnoresLateCallback() = runBlocking(Dispatchers.Main) {
        val stopped = CompletableDeferred<Unit>()
        val progress = FavouriteSearchProgress(1, 2, 1, 0)
        coEvery { catalog.preview(ScrobblerService.MAL, ids, null, any()) } returns
            FavouritePreview(emptyList(), emptyList(), 0, 0)
        coEvery { catalog.preview(site, ids, null, any()) } coAnswers {
            val report = arg<(FavouriteSearchProgress) -> Unit>(3)
            report(progress)
            try {
                awaitCancellation()
            } finally {
                report(FavouriteSearchProgress(2, 2, 1, 1))
                stopped.complete(Unit)
            }
        }
        val model = newModel()
        model.search(linkedSetOf(ScrobblerService.MAL, site), ids)
        withTimeout(5000) {
            model.state.first { it is BulkTrackerLinkState.Searching && it.progress != null }
            assertEquals(BulkTrackerLinkState.Searching(site, 2, 2, null, progress), model.state.value)
            model.cancelSearch()
            stopped.await()
        }
        assertSame(BulkTrackerLinkState.ChooseService, model.state.value)
    }

    @Test
    fun cancellingNextBatchRestoresPreviousReview() = runBlocking(Dispatchers.Main) {
        val page = FavouritePreview(emptyList(), emptyList(), 1, 0)
        coEvery { catalog.preview(site, ids, null, any()) } returns page
        val model = newModel()
        model.search(setOf(site), ids)
        val previous = withTimeout(5000) { model.state.first { it is BulkTrackerLinkState.Catalogue } }
            as BulkTrackerLinkState.Catalogue
        coEvery { catalog.preview(site, ids, previous.review.sites[site.id], any()) } coAnswers {
            arg<(FavouriteSearchProgress) -> Unit>(3)(FavouriteSearchProgress(0, 1, 0, 0))
            awaitCancellation()
        }
        model.search(setOf(site), ids, previous)
        withTimeout(5000) {
            model.state.first { it is BulkTrackerLinkState.Searching && it.progress != null }
        }
        model.cancelSearch()
        assertSame(previous, model.state.value)
    }
    @Test
    fun disposingDialogCancelsQueryAndReopenedDialogUsesOnlyNewSelection() = runBlocking(Dispatchers.Main) {
        val newIds = setOf(7L)
        val ended = CompletableDeferred<Unit>()
        val initial = FavouriteSearchProgress(0, 2, 0, 0)
        coEvery { catalog.preview(site, ids, null, any()) } coAnswers {
            val report = arg<(FavouriteSearchProgress) -> Unit>(3)
            report(initial)
            try {
                awaitCancellation()
            } finally {
                report(FavouriteSearchProgress(1, 2, 0, 1))
                ended.complete(Unit)
            }
        }
        coEvery { catalog.preview(site, newIds, null, any()) } returns
            FavouritePreview(emptyList(), emptyList(), 1, 0)
        val first = newSession()
        val second = newSession()
        try {
            val oldModel = model(first)
            oldModel.search(setOf(site), ids)
            withTimeout(5000) { oldModel.state.first { it is BulkTrackerLinkState.Searching && it.progress == initial } }
            first.close()
            withTimeout(5000) { ended.await() }

            val newModel = model(second)
            assertNotSame(oldModel, newModel)
            assertSame(BulkTrackerLinkState.ChooseService, newModel.state.value)
            newModel.search(setOf(site), newIds)
            withTimeout(5000) { newModel.state.first { it is BulkTrackerLinkState.Catalogue } }
            coVerify(exactly = 1) { catalog.preview(site, ids, null, any()) }
            coVerify(exactly = 1) { catalog.preview(site, newIds, null, any()) }
        } finally {
            first.close()
            second.close()
        }
    }

    @Test
    fun reopenedDialogRejectsReviewAndNextBatchFromPreviousSelection() = runBlocking(Dispatchers.Main) {
        // Work 3 is in both selections, so only the check on the review itself can reject applying it.
        val newIds = setOf(3L, 7L)
        val oldWork = CatalogueFavourite(3L, "source", "https://example.com/work", "Old", emptySet(), "MANGA")
        val oldMatch = FavouriteCandidate(
            oldWork,
            mockk<TrackingSiteItemEntity> {
                every { service } returns site.id
                every { remoteId } returns 2L
            },
        )
        coEvery { catalog.preview(site, ids, null, any()) } returns
            FavouritePreview(listOf(oldMatch), emptyList(), 1, 0)
        val first = newSession()
        val second = newSession()
        try {
            val oldModel = model(first)
            oldModel.search(setOf(site), ids)
            val oldReview = withTimeout(5000) { oldModel.state.first { it is BulkTrackerLinkState.Catalogue } }
                as BulkTrackerLinkState.Catalogue
            first.close()

            val newModel = model(second)
            assertSame(BulkTrackerLinkState.ChooseService, newModel.state.value)
            newModel.search(setOf(site), newIds, oldReview)
            newModel.awaitStartedJobs()
            assertSame(BulkTrackerLinkState.ChooseService, newModel.state.value)
            coVerify(exactly = 0) { catalog.preview(site, newIds, any(), any()) }

            val keys = setOf(oldMatch.key)
            assertEquals(listOf(oldMatch), oldReview.review.selected(keys))
            newModel.applyCatalogue(oldReview, newIds, keys)
            newModel.awaitStartedJobs()
            assertSame(BulkTrackerLinkState.ChooseService, newModel.state.value)
            coVerify(exactly = 0) { catalog.apply(any(), any(), any()) }
        } finally {
            first.close()
            second.close()
        }
    }

    private val parentFactory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: KClass<T>, extras: CreationExtras): T =
            newModel() as T
    }

    private val parent: HasDefaultViewModelProviderFactory = mockk {
        every { defaultViewModelProviderFactory } returns parentFactory
        every { defaultViewModelCreationExtras } returns CreationExtras.Empty
    }

    private fun newModel() = BulkTrackerLinkViewModel(catalog, mockk(), emptySet()).also(models::add)

    /** A wrongly accepted call is only queued on Main, so let it finish before asserting that nothing happened. */
    private suspend fun BulkTrackerLinkViewModel.awaitStartedJobs() =
        withTimeout(5000) { viewModelScope.coroutineContext.job.children.toList().joinAll() }

    private fun newSession() = BulkTrackerDialogSession(parent)

    private fun model(session: BulkTrackerDialogSession): BulkTrackerLinkViewModel =
        ViewModelProvider.create(session)[BulkTrackerLinkViewModel::class]
}
