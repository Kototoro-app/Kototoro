package org.skepsun.kototoro.scrobbling.common.ui.config

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.library.FavouriteCatalogueReview
import org.skepsun.kototoro.core.library.FavouritePreview
import org.skepsun.kototoro.core.library.FavouriteSearchProgress
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService

@OptIn(ExperimentalCoroutinesApi::class)
class BulkTrackerLinkViewModelTest {
    private val catalog = mockk<BulkTrackerCatalogLinker>()
    private val site = ScrobblerService.ANILIST
    private val ids = setOf(3L, 5L)

    @BeforeEach
    fun setUp() = Dispatchers.setMain(Dispatchers.Unconfined)

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun secondSiteReportsItsOwnProgressAndCancelIgnoresLateCallback() = runBlocking {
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
        val model = BulkTrackerLinkViewModel(catalog, mockk(), emptySet())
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
    fun cancellingNextBatchRestoresPreviousReview() = runBlocking {
        val page = FavouritePreview(emptyList(), emptyList(), 1, 0)
        val previous = BulkTrackerLinkState.Catalogue(FavouriteCatalogueReview().append(site.id, page))
        coEvery { catalog.preview(site, ids, previous.review.sites[site.id], any()) } coAnswers {
            arg<(FavouriteSearchProgress) -> Unit>(3)(FavouriteSearchProgress(0, 1, 0, 0))
            awaitCancellation()
        }
        val model = BulkTrackerLinkViewModel(catalog, mockk(), emptySet())
        model.search(setOf(site), ids, previous)
        withTimeout(5000) {
            model.state.first { it is BulkTrackerLinkState.Searching && it.progress != null }
        }
        model.cancelSearch()
        assertSame(previous, model.state.value)
    }
}
