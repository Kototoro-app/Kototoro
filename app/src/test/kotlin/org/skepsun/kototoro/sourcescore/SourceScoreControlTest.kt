package org.skepsun.kototoro.sourcescore

import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.library.sourcescore.SourceProbeRecorder
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreService
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreStateStore
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreSwitches
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.settings.SourceScoreSettingsViewModel
import org.skepsun.kototoro.sourcescore.data.SourceScoreDao
import org.skepsun.kototoro.sourcescore.data.SourceScoreEntity
import org.skepsun.kototoro.sourcescore.domain.SourceScoreRegion

@OptIn(ExperimentalCoroutinesApi::class)
class SourceScoreControlTest {

    private var download = true
    private var adult = false
    private var region = SourceScoreRegion.CN
    private val settings = mockk<AppSettings> {
        every { isSourceScoreDownloadEnabled } answers { download }
        every { isSourceScoreDownloadEnabled = any() } answers { download = firstArg() }
        every { isSourceScoreAdultEnabled } answers { adult }
        every { isSourceScoreAdultEnabled = any() } answers { adult = firstArg() }
        every { sourceScoreRegion } answers { region }
        every { sourceScoreRegion = any() } answers { region = firstArg() }
        every { observe(*anyVararg()) } returns emptyFlow()
    }

    private val dao = object : SourceScoreDao {
        val rows = CopyOnWriteArrayList<SourceScoreEntity>()
        var isBroken = false
        var gate: CompletableDeferred<Unit>? = null

        /** Somebody has started to empty the table since [gate] was closed. */
        var isClearing = CompletableDeferred<Unit>()
        override suspend fun findAll() = rows.toList()
        override suspend fun count() = rows.size
        override suspend fun insertAll(rows: List<SourceScoreEntity>) {
            this.rows += rows
        }

        override suspend fun clear() {
            isClearing.complete(Unit)
            gate?.await()
            if (isBroken) error("disk")
            rows.clear()
        }
    }
    private val store = object : SourceScoreStateStore {
        var value: String? = null
        override fun read() = value
        override fun write(value: String?) {
            this.value = value
        }
    }
    private val api = mockk<SourceScoreApi> {
        coEvery { scores(any(), any()) } answers {
            SourceScoreResponse.Updated(
                """{"schema":1,"algo":1,"region":"${firstArg<String>()}","generated_at":${System.currentTimeMillis() / 1000},
                "window_days":30,"priors":{"manga":{"st":0.6}},"sources":[{"id":"SITE","m":"manga","st":0.1,"pop":0.5,"n":100,
                "nr":40,"ch":0.0,"ops":[null,0.9,null,null]}]}""",
                null,
            )
        }
    }
    private val service = SourceScoreService(
        probes = MemoryProbeDao(), scores = dao, api = api, stateStore = store,
        switches = { SourceScoreSwitches(download, adult, region) },
    )
    private val ranker = SourceScoreRanker(service)
    private val recorder = mockk<SourceProbeRecorder>()
    private val scheduler = mockk<SourceScoreWorker.Scheduler>(relaxed = true)
    private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val control = SourceScoreControl(settings, service, ranker, recorder, scheduler, processScope)

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() {
        processScope.cancel()
        Dispatchers.resetMain()
    }

    private fun download() = runBlocking {
        control.setDownloadEnabled(true).join()
        assertEquals(1, dao.rows.size)
        assertTrue(ranker.board().hasCommunity)
        dao.isClearing = CompletableDeferred()
    }

    @Test
    fun `turning scores off and leaving the page at once still removes them and asks for nothing more`() = runBlocking {
        download()
        val gate = CompletableDeferred<Unit>()
        dao.gate = gate
        val store = ViewModelStore()
        val page = SourceScoreSettingsViewModel(settings, service, control).also { store.put("page", it) }
        val pageJob = page.viewModelScope.coroutineContext.job
        page.setDownloadEnabled(false)
        dao.isClearing.await()
        store.clear()
        pageJob.join()
        assertTrue(pageJob.isCancelled, "everything the page had started is gone")
        // The database has not even answered yet.
        assertFalse(ranker.board().hasCommunity)
        assertNull(service.community())
        assertTrue(service.isCleanupPending(), "written down in case the process ends here")
        gate.complete(Unit)
        processScope.coroutineContext.job.children.forEach { it.join() }
        assertEquals(0, dao.rows.size)
        assertNull(this@SourceScoreControlTest.store.value)
        assertFalse(service.isCleanupPending())
        assertFalse(ranker.board().hasCommunity)
        control.onPageOpened().join()
        service.sync(force = true)
        coVerify(exactly = 1) { api.scores(any(), any()) }
    }

    @Test
    fun `off and quickly on again still removes the old scores before the new ones come`() = runBlocking {
        download()
        val gate = CompletableDeferred<Unit>()
        dao.gate = gate
        val off = control.setDownloadEnabled(false)
        val on = control.setDownloadEnabled(true)
        dao.isClearing.await()
        assertTrue(service.isCleanupPending(), "turning them on did not take it back")
        assertNull(service.community())
        assertFalse(ranker.board().hasCommunity)
        coVerify(exactly = 1) { api.scores(any(), any()) }
        val storedAtRequest = CopyOnWriteArrayList<Pair<Int, String?>>()
        coEvery { api.scores(any(), any()) } answers {
            storedAtRequest += dao.rows.size to secondArg<String?>()
            SourceScoreResponse.HttpError(503)
        }
        gate.complete(Unit)
        joinAll(off, on)
        assertTrue(storedAtRequest.isNotEmpty())
        assertTrue(storedAtRequest.all { it == (0 to null) }, "asked with something left: $storedAtRequest")
        assertEquals(0, dao.rows.size, "the old ones are gone though no new ones came")
        assertFalse(service.isCleanupPending())
        assertNull(service.community())
    }

    @Test
    fun `a removal the database refused is left for the worker`() = runBlocking {
        download()
        dao.isBroken = true
        control.setDownloadEnabled(false).join()
        assertTrue(service.isCleanupPending())
        assertNull(service.community())
        assertFalse(ranker.board().hasCommunity)
        verify(atLeast = 1) { scheduler.enqueue() }
        dao.isBroken = false
        service.sync()
        assertEquals(0, dao.rows.size)
        assertFalse(service.isCleanupPending())
    }

    @Test
    fun `another region drops the old one at once and downloads its own`() = runBlocking {
        download()
        assertNull(control.setRegion(SourceScoreRegion.CN))
        val answer = CompletableDeferred<Unit>()
        coEvery { api.scores("EU", any()) } coAnswers {
            answer.await()
            SourceScoreResponse.HttpError(503)
        }
        val work = control.setRegion(SourceScoreRegion.EU)!!
        assertFalse(ranker.board().hasCommunity)
        assertNull(service.community())
        answer.complete(Unit)
        work.join()
        assertFalse(ranker.board().hasCommunity, "the old region is no substitute")
    }

    @Test
    fun `the adult switch works on the scores at hand`() = runBlocking {
        download()
        control.setAdultEnabled(true).join()
        assertEquals(true, service.community()?.includeAdult)
        control.setAdultEnabled(false).join()
        assertEquals(false, service.community()?.includeAdult)
        assertNotNull(service.community())
    }

    @Test
    fun `statistics that could not be removed are not reported as gone`() = runBlocking {
        coEvery { recorder.clear() } returns false
        assertFalse(control.clearLocalStats())
        coEvery { recorder.clear() } throws IllegalStateException("db")
        assertFalse(control.clearLocalStats())
        coEvery { recorder.clear() } returns true
        assertTrue(control.clearLocalStats())
    }
}
