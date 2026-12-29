package org.skepsun.kototoro.sourcescore

import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.preference.PreferenceManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.library.sourcescore.SourceProbeRecorder
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreService
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreStateStore
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreSwitches
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreCrypto
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreUploadKeyState
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreUploadKeyStore
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreUploadPreview
import org.skepsun.kototoro.core.library.sourcescore.SourceScoreUploadResult
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.AppSettingsRealPrefsFixture
import org.skepsun.kototoro.sourcescore.SourceScoreApi
import org.skepsun.kototoro.sourcescore.SourceScoreLimits
import org.skepsun.kototoro.sourcescore.SourceScoreMeta
import org.skepsun.kototoro.sourcescore.SourceScoreMetaResponse
import org.skepsun.kototoro.sourcescore.SourceScoreUploadResponse
import org.skepsun.kototoro.settings.SourceScoreSettingsViewModel
import org.skepsun.kototoro.settings.SourceScoreUploadDialog
import org.skepsun.kototoro.sourcescore.data.SourceScoreDao
import org.skepsun.kototoro.sourcescore.data.SourceScoreEntity
import org.skepsun.kototoro.sourcescore.data.SourceProbeEntity
import org.skepsun.kototoro.sourcescore.domain.LatencyHistogram
import org.skepsun.kototoro.sourcescore.domain.SourceScoreDays
import org.skepsun.kototoro.sourcescore.domain.SourceScoreRegion
import org.skepsun.kototoro.sourcescore.domain.SourceScoreUploadState
import org.skepsun.kototoro.sourcescore.domain.SourceScoreUploadState as UploadState

@OptIn(ExperimentalCoroutinesApi::class)
class SourceScoreControlTest {

    private var download = true
    private var adult = false
    private var region = SourceScoreRegion.CN
    private var uploadEnabled = false
    private var uploadSince = 0L
    private var commitSucceeds = true
    private val settings = mockk<AppSettings> {
        every { isSourceScoreDownloadEnabled } answers { download }
        every { isSourceScoreDownloadEnabled = any() } answers { download = firstArg() }
        every { isSourceScoreAdultEnabled } answers { adult }
        every { isSourceScoreAdultEnabled = any() } answers { adult = firstArg() }
        every { sourceScoreRegion } answers { region }
        every { sourceScoreRegion = any() } answers { region = firstArg() }
        every { isSourceScoreUploadEnabled } answers { uploadEnabled }
        every { isSourceScoreUploadEnabled = any() } answers { uploadEnabled = firstArg() }
        every { sourceScoreUploadSince } answers { uploadSince }
        every { sourceScoreUploadSince = any() } answers { uploadSince = firstArg() }
        every { sourceScoreUploadState } answers { null }
        every { updateSourceScoreUpload(any(), any()) } answers {
            val enabled = firstArg<Boolean>()
            val since = secondArg<Long>()
            if (commitSucceeds) {
                uploadEnabled = enabled
                uploadSince = if (enabled) since else 0L
            }
            commitSucceeds
        }
        every { updateSourceScoreUpload(any(), any(), any()) } answers {
            val enabled = firstArg<Boolean>()
            val since = secondArg<Long>()
            if (commitSucceeds) {
                uploadEnabled = enabled
                uploadSince = if (enabled) since else 0L
            }
            commitSucceeds
        }
        every { updateSourceScoreUploadState(any()) } returns true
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
        override fun write(value: String?): Boolean {
            this.value = value
            return true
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

    @Test
    fun `upload stays off when the key store cannot seal a key`() = runBlocking {
        assertFalse(control.canEnableUpload(), "the JVM key store is intentionally unavailable")
        control.setUploadEnabled(true).join()
        assertFalse(uploadEnabled, "the preference never turns on without a sealed key")
        assertEquals(0L, uploadSince)
        verify(exactly = 0) { scheduler.onUploadSwitched() }
    }

    @Test
    fun `turning upload off clears the prefs and asks the scheduler to withdraw`() = runBlocking {
        uploadEnabled = true
        uploadSince = 20_000L
        control.setUploadEnabled(false, withdraw = true).join()
        assertFalse(uploadEnabled)
        assertEquals(0L, uploadSince)
        verify(exactly = 1) { scheduler.onUploadSwitched() }
    }

    // --- Upload transitions with a controllable key store and real service ---

    private class ControllableKeyStore(initial: ByteArray? = ByteArray(32) { (it + 3).toByte() }) : SourceScoreUploadKeyStore {
        val accessThreads = CopyOnWriteArrayList<String>()
        @Volatile
        var createTimedOut = false
        @Volatile
        var state: SourceScoreUploadKeyState =
            initial?.let { SourceScoreUploadKeyState.Present(it.copyOf()) } ?: SourceScoreUploadKeyState.NotFound
        var creations = 0
        var deletions = 0
        var onCreateEntered: CountDownLatch? = null
        var onCreateRelease: CountDownLatch? = null
        private val secret = ByteArray(32) { (it + 11).toByte() }

        override fun isAvailable(): Boolean {
            accessThreads += Thread.currentThread().name
            return true
        }
        override fun read(): SourceScoreUploadKeyState {
            accessThreads += Thread.currentThread().name
            return when (val current = state) {
                is SourceScoreUploadKeyState.Present -> SourceScoreUploadKeyState.Present(current.key.copyOf())
                else -> current
            }
        }
        override fun getOrCreate(): ByteArray? {
            accessThreads += Thread.currentThread().name
            creations++
            when (state) {
                is SourceScoreUploadKeyState.Present -> return (state as SourceScoreUploadKeyState.Present).key.copyOf()
                SourceScoreUploadKeyState.TransientUnavailable,
                SourceScoreUploadKeyState.Corrupted -> return null
                SourceScoreUploadKeyState.NotFound -> Unit
            }
            onCreateEntered?.countDown()
            val released = onCreateRelease?.await(5, TimeUnit.SECONDS) ?: true
            if (!released) createTimedOut = true
            state = SourceScoreUploadKeyState.Present(secret.copyOf())
            return secret.copyOf()
        }
        override fun delete() {
            accessThreads += Thread.currentThread().name
            deletions++
            state = SourceScoreUploadKeyState.NotFound
        }
    }

    private class UploadStore : SourceScoreStateStore {
        var value: String? = null
        var writes = 0
        var onWriteUpload: ((Boolean, Long, String?) -> Boolean)? = null
        override fun read() = value
        override fun write(value: String?): Boolean {
            this.value = value
            return true
        }
        override fun writeUpload(enabled: Boolean, since: Long, state: String?): Boolean {
            writes++
            val committed = onWriteUpload?.invoke(enabled, since, state) ?: true
            if (!committed) return false
            value = state
            return true
        }
    }

    private inner class UploadFixture(
        val keyStore: ControllableKeyStore = ControllableKeyStore(),
    ) {
        var now = SourceScoreDays.parse("2026-12-28")!! * DAY_MILLIS + 12 * HOUR_MILLIS
        val uploadStore = UploadStore().also { store ->
            store.onWriteUpload = { enabled, since, state ->
                settings.updateSourceScoreUpload(enabled, since, state)
            }
        }
        val probes = MemoryProbeDao()
        val uploadApi = mockk<SourceScoreApi> {
            coEvery { meta(any()) } coAnswers {
                val today = SourceScoreDays.today(now)
                SourceScoreMetaResponse.Ok(
                    SourceScoreMeta(
                        powBits = 0,
                        today = SourceScoreDays.format(today),
                        uploadFrom = SourceScoreDays.format(today - 3),
                        uploadTo = SourceScoreDays.format(today - 1),
                        withdrawFrom = SourceScoreDays.format(today - 7),
                        withdrawTo = SourceScoreDays.format(today - 1),
                        limits = SourceScoreLimits(bodyBytes = 65_536, rows = 256, sources = 128, writesPerDay = 4),
                    ),
                )
            }
            coEvery { postProbes(any(), any()) } returns SourceScoreUploadResponse.Accepted(
                """{"accepted":1,"dropped":{"source":0,"duplicate":0,"zero":0}}""",
            )
        }
        val service = SourceScoreService(
            probes = probes,
            scores = dao,
            api = uploadApi,
            stateStore = store,
            switches = { SourceScoreSwitches(download, adult, region, uploadEnabled) },
            nowMillis = { now },
            uploadStateStore = uploadStore,
            uploadSinceDay = { uploadSince },
            uploadKeyStore = keyStore,
        )
        val control = SourceScoreControl(
            settings = settings,
            service = service,
            ranker = SourceScoreRanker(service),
            recorder = recorder,
            scheduler = scheduler,
            scope = processScope,
            nowMillis = { now },
        )
        fun enable() = control.setUploadEnabled(true)
    }

    @Test
    fun `enabling sets the next UTC day at 2359 and re-enabling the same day keeps it`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "upload is disabled in Pure")
        val fixture = UploadFixture()
        fixture.now = SourceScoreDays.parse("2026-12-27")!! * DAY_MILLIS + 23 * HOUR_MILLIS + 59 * MINUTE_MILLIS
        val expected = SourceScoreDays.parse("2026-12-28")!!
        fixture.enable().join()
        assertTrue(uploadEnabled)
        assertEquals(expected, uploadSince)
        fixture.control.setUploadEnabled(false).join()
        assertFalse(uploadEnabled)
        assertEquals(0L, uploadSince)
        fixture.enable().join()
        assertTrue(uploadEnabled)
        assertEquals(expected, uploadSince, "re-enabling the same day must not include that day's history")
        assertEquals(SourceScoreUploadBlocker.NONE, fixture.control.uploadEnableBlocker())
    }

    @Test
    fun `a failed preference commit never reports upload enabled`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "upload is disabled in Pure")
        val fixture = UploadFixture()
        commitSucceeds = false
        fixture.enable().join()
        assertFalse(uploadEnabled)
        assertEquals(0L, uploadSince)
        assertEquals(SourceScoreUploadKeyState.NotFound, fixture.keyStore.state, "a failed commit drops the newly created key")
        assertEquals(SourceScoreUploadState(), fixture.service.uploadState())
        verify(exactly = 0) { scheduler.onUploadSwitched() }
    }

    @Test
    fun `a barrier keeps rapid on then off transitions serialized with the final intent off`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "upload is disabled in Pure")
        val keyStore = ControllableKeyStore(initial = null)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        keyStore.onCreateEntered = entered
        keyStore.onCreateRelease = release
        val fixture = UploadFixture(keyStore)
        val on = fixture.enable()
        assertTrue(entered.await(5, TimeUnit.SECONDS), "enable did not reach the key creation barrier")
        assertFalse(on.isCompleted, "enable is still blocked inside the key store")
        val off = fixture.control.setUploadEnabled(false)
        assertFalse(off.isCompleted, "disable must queue behind the in-flight enable")
        release.countDown()
        joinAll(on, off)
        assertFalse(keyStore.createTimedOut, "the key creation barrier timed out")
        assertFalse(uploadEnabled, "the last intent wins")
        assertEquals(0L, uploadSince)
        assertEquals(SourceScoreUploadKeyState.NotFound, keyStore.state)
        assertEquals(SourceScoreUploadState(), fixture.service.uploadState())
        verify(atLeast = 1) { scheduler.onUploadSwitched() }
    }

    @Test
    fun `a barrier keeps rapid on then off and then on transitions ending on`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "upload is disabled in Pure")
        val fixture = UploadFixture()
        fixture.enable().join()
        assertTrue(uploadEnabled)
        val off = fixture.control.setUploadEnabled(false)
        val on = fixture.control.setUploadEnabled(true)
        joinAll(off, on)
        assertTrue(uploadEnabled, "the last intent wins")
        assertEquals(SourceScoreDays.today(fixture.now) + 1, uploadSince)
    }

    @Test
    fun `pending withdrawal blocks enabling until the real queue is withdrawn or expires`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "upload is disabled in Pure")
        val fixture = UploadFixture()
        val today = SourceScoreDays.today(fixture.now)
        fixture.uploadStore.value = UploadState(uploadedDays = setOf(today - 1)).encode()
        uploadEnabled = true
        uploadSince = today - 1
        fixture.control.setUploadEnabled(false, withdraw = true).join()
        assertFalse(uploadEnabled)
        val queued = fixture.service.uploadState()
        assertEquals(setOf(today - 1), queued.withdrawDays)
        assertEquals(SourceScoreUploadBlocker.WITHDRAW_PENDING, fixture.control.uploadEnableBlocker())
        assertFalse(fixture.control.canEnableUpload())
        assertEquals(setOf(today - 1), fixture.control.pendingWithdrawDays())
        fixture.enable().join()
        assertFalse(uploadEnabled, "withdrawal must finish before upload can be enabled again")
        assertEquals(setOf(today - 1), fixture.service.uploadState().withdrawDays)
        // Withdraw the queued day, then enabling works again with a fresh key and next UTC day.
        assertEquals(SourceScoreUploadResult.WITHDRAWN, fixture.service.withdrawOnce())
        assertTrue(fixture.service.uploadState().withdrawDays.isEmpty())
        assertEquals(SourceScoreUploadBlocker.NONE, fixture.control.uploadEnableBlocker())
        fixture.enable().join()
        assertTrue(uploadEnabled)
        assertEquals(today + 1, uploadSince)
    }

    @Test
    fun `adult or region change immediately invalidates the upload generation`() = runBlocking {
        val fixture = UploadFixture()
        fixture.enable().join()
        val before = fixture.service.uploadAuthorizationGeneration()
        adult = true
        fixture.control.setAdultEnabled(false).join()
        assertTrue(fixture.service.uploadAuthorizationGeneration() > before)
        verify(atLeast = 1) { scheduler.onUploadPrivacyChanged() }
        val next = fixture.service.uploadAuthorizationGeneration()
        fixture.control.setRegion(SourceScoreRegion.EU)?.join()
        assertTrue(fixture.service.uploadAuthorizationGeneration() > next)
    }

    @Test
    fun `real settings flow previews before enabling, explains, enables the next UTC day and previews after`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "upload is disabled in Pure")
        val fixture = UploadFixture()
        val viewModel = SourceScoreSettingsViewModel(settings, fixture.service, fixture.control)
        viewModel.showUploadPreview()
        val before = viewModel.dialog.value as SourceScoreUploadDialog.Preview
        assertNull(before.json)
        assertFalse(before.isLoading)
        assertNotNull(before.expectedStartDay)
        viewModel.dismissUploadDialog()

        viewModel.onUploadSwitchChanged(true)
        assertEquals(
            SourceScoreUploadDialog.EnableExplanation,
            withTimeout(5_000) { viewModel.dialog.first { it != null } },
        )
        viewModel.confirmUploadEnabled()
        withTimeout(5_000) {
            while (!uploadEnabled) delay(5)
        }
        val expectedStart = SourceScoreDays.today(fixture.now) + 1
        assertEquals(expectedStart, uploadSince)

        viewModel.showUploadPreview()
        val after = withTimeout(5_000) {
            viewModel.dialog.first { it is SourceScoreUploadDialog.Preview && !it.isLoading }
        } as SourceScoreUploadDialog.Preview
        assertNull(after.json, "the authorized day has not finished yet")
        assertEquals(SourceScoreDays.format(expectedStart), after.expectedStartDay)
        verify(atLeast = 1) { scheduler.onUploadSwitched() }
    }

    @Test
    fun `a withdrawal queued behind a barrier is not dropped by an immediate re-enable`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "upload is disabled in Pure")
        val fixture = UploadFixture()
        val today = SourceScoreDays.today(fixture.now)
        fixture.uploadStore.value = UploadState(uploadedDays = setOf(today - 1)).encode()
        uploadEnabled = true
        uploadSince = today - 1
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val releasedInTime = AtomicBoolean(false)
        every { settings.updateSourceScoreUpload(any(), any()) } answers {
            val enabled = firstArg<Boolean>()
            val since = secondArg<Long>()
            entered.countDown()
            releasedInTime.set(release.await(5, TimeUnit.SECONDS))
            if (commitSucceeds) {
                uploadEnabled = enabled
                uploadSince = if (enabled) since else 0L
            }
            commitSucceeds
        }
        // Hold the single FIFO consumer in a preceding transition, then queue both the withdrawal and the re-enable.
        val before = fixture.enable()
        assertTrue(entered.await(5, TimeUnit.SECONDS), "the preceding transition did not reach its commit barrier")
        val off = fixture.control.setUploadEnabled(false, withdraw = true)
        val on = fixture.control.setUploadEnabled(true)
        assertFalse(before.isCompleted)
        assertFalse(off.isCompleted, "the withdrawal is queued behind the preceding transition")
        assertFalse(on.isCompleted, "the re-enable is queued behind the withdrawal")
        release.countDown()
        joinAll(before, off, on)
        assertTrue(releasedInTime.get(), "the transition barrier timed out")
        assertFalse(uploadEnabled, "the persisted withdrawal queue must refuse the later enable")
        assertEquals(setOf(today - 1), fixture.service.uploadState().withdrawDays)
        assertEquals(SourceScoreUploadBlocker.WITHDRAW_PENDING, fixture.control.uploadEnableBlocker())
    }

    @Test
    fun `a failed withdrawal commit keeps the withdrawal intent and rejects the next enable`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "upload is disabled in Pure")
        val fixture = UploadFixture()
        val today = SourceScoreDays.today(fixture.now)
        fixture.uploadStore.value = UploadState(uploadedDays = setOf(today - 1)).encode()
        uploadEnabled = true
        uploadSince = today - 1
        commitSucceeds = false
        fixture.control.setUploadEnabled(false, withdraw = true).join()
        assertTrue(uploadEnabled, "the failed disable rolls back the switch")
        assertEquals(today - 1, uploadSince)
        assertTrue(fixture.service.uploadState().withdrawDays.isEmpty())
        assertTrue(fixture.control.pendingWithdrawIntent.value)
        assertEquals(SourceScoreUploadBlocker.WITHDRAW_PENDING, fixture.control.uploadEnableBlocker())
        assertEquals(SourceScoreUploadError.WITHDRAW_NOT_SAVED, fixture.control.consumeUploadFailure())

        commitSucceeds = true
        val writesAfterFailure = fixture.uploadStore.writes
        val keyAccessesAfterFailure = fixture.keyStore.accessThreads.size
        fixture.control.setUploadEnabled(true).join()
        assertTrue(fixture.control.pendingWithdrawIntent.value, "enable must not clear the withdrawal intent")
        assertTrue(uploadEnabled)
        assertEquals(today - 1, uploadSince)
        assertEquals(setOf(today - 1), fixture.service.uploadState().uploadedDays)
        assertTrue(fixture.service.uploadState().withdrawDays.isEmpty())
        assertEquals(writesAfterFailure, fixture.uploadStore.writes, "a rejected enable must not write upload preferences")
        assertEquals(keyAccessesAfterFailure, fixture.keyStore.accessThreads.size, "a rejected enable must not touch the key store")
        verify(exactly = 0) { settings.updateSourceScoreUpload(any(), any()) }
        verify(exactly = 0) { scheduler.onUploadSwitched() }
        assertEquals(SourceScoreUploadBlocker.WITHDRAW_PENDING, fixture.control.uploadEnableBlocker())

        fixture.control.setUploadEnabled(false, withdraw = true).join()
        assertFalse(fixture.control.pendingWithdrawIntent.value)
        assertFalse(uploadEnabled)
        assertEquals(setOf(today - 1), fixture.service.uploadState().withdrawDays)
        assertTrue(fixture.uploadStore.writes > writesAfterFailure, "the withdrawal retry must persist")
        verify(exactly = 1) { scheduler.onUploadSwitched() }
        assertEquals(SourceScoreUploadBlocker.WITHDRAW_PENDING, fixture.control.uploadEnableBlocker())
    }

    @Test
    fun `closing upload revokes post admission synchronously while the io consumer is blocked`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "upload is disabled in Pure")
        val fixture = UploadFixture()
        val today = SourceScoreDays.today(fixture.now)
        uploadEnabled = true
        uploadSince = today - 1
        fixture.probes.upsert(
            SourceProbeEntity(
                day = today - 1,
                source = "MIKAN",
                medium = "manga",
                op = "details",
                isAdult = false,
                ok = 10,
                fail = 1,
                empty = 0,
                challenge = 0,
                latencyHistogram = LatencyHistogram(List(12) { if (it == 0) 10 else 0 }).encode(),
            ),
        )
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val releasedInTime = AtomicBoolean(false)
        every { settings.updateSourceScoreUpload(any(), any()) } answers {
            val enabled = firstArg<Boolean>()
            val since = secondArg<Long>()
            entered.countDown()
            releasedInTime.set(release.await(5, TimeUnit.SECONDS))
            if (commitSucceeds) {
                uploadEnabled = enabled
                uploadSince = if (enabled) since else 0L
            }
            commitSucceeds
        }
        val blockingEnable = fixture.enable()
        assertTrue(entered.await(5, TimeUnit.SECONDS), "the preceding transition did not reach its commit barrier")
        val close = fixture.control.setUploadEnabled(false, withdraw = false)
        assertFalse(close.isCompleted, "the close transition is queued behind the blocked consumer")
        assertTrue(uploadEnabled, "the consumer has not persisted the close yet")

        // Even though the switch and state are still the old ones, final POST admission must reject immediately.
        assertEquals(SourceScoreUploadResult.CANCELLED, fixture.service.uploadOnce())
        coVerify(exactly = 0) { fixture.uploadApi.postProbes(any(), any()) }

        release.countDown()
        joinAll(blockingEnable, close)
        assertTrue(releasedInTime.get(), "the transition barrier timed out")
        assertFalse(uploadEnabled)
        coVerify(exactly = 0) { fixture.uploadApi.postProbes(any(), any()) }

        // After the close command finished, its revocation count is released and a later upload can proceed.
        assertTrue(fixture.service.prepareUpload())
        uploadEnabled = true
        uploadSince = today - 1
        assertEquals(SourceScoreUploadResult.UPLOADED, fixture.service.uploadOnce())
        coVerify(exactly = 1) { fixture.uploadApi.postProbes(any(), any()) }
    }

    @Test
    fun `a cancelled command does not drop a queued withdrawal while the scope stays active`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "upload is disabled in Pure")
        val fixture = UploadFixture()
        val today = SourceScoreDays.today(fixture.now)
        uploadEnabled = true
        uploadSince = today - 1
        fixture.uploadStore.value = UploadState(uploadedDays = setOf(today - 1)).encode()
        val delegate = fixture.uploadStore.onWriteUpload!!
        val firstWriteEntered = CountDownLatch(1)
        val releaseFirstWrite = CountDownLatch(1)
        val releasedInTime = AtomicBoolean(false)
        val cancellationInjected = AtomicBoolean(false)
        var failOnce = true
        fixture.uploadStore.onWriteUpload = { enabled, since, state ->
            if (failOnce) {
                failOnce = false
                firstWriteEntered.countDown()
                releasedInTime.set(releaseFirstWrite.await(5, TimeUnit.SECONDS))
                cancellationInjected.set(true)
                throw CancellationException("cancelled disable transition")
            }
            delegate(enabled, since, state)
        }
        val cancelled = fixture.control.setUploadEnabled(false, withdraw = false)
        assertTrue(firstWriteEntered.await(5, TimeUnit.SECONDS), "the first command did not reach persistence")
        val withdrawal = fixture.control.setUploadEnabled(false, withdraw = true)
        assertFalse(withdrawal.isCompleted, "the withdrawal is queued behind the cancelled command")
        releaseFirstWrite.countDown()
        joinAll(cancelled, withdrawal)

        assertTrue(cancellationInjected.get(), "the cancellation was not injected")
        assertTrue(releasedInTime.get(), "the cancellation barrier timed out")
        assertFalse(uploadEnabled, "the queued withdrawal must still run after the cancelled command")
        assertFalse(fixture.control.pendingWithdrawIntent.value)
        assertEquals(setOf(today - 1), fixture.service.uploadState().withdrawDays)
        assertEquals(fixture.service.uploadState(), SourceScoreUploadState.decode(fixture.uploadStore.value))
        verify(atLeast = 1) { scheduler.onUploadSwitched() }
    }

    @Test
    fun `upload transitions run key store and commits off the calling thread without blocking`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "upload is disabled in Pure")
        val keyStore = ControllableKeyStore(initial = null)
        val keyEntered = CountDownLatch(1)
        val keyRelease = CountDownLatch(1)
        keyStore.onCreateEntered = keyEntered
        keyStore.onCreateRelease = keyRelease
        val commitThreads = CopyOnWriteArrayList<String>()
        val commitEntered = CountDownLatch(1)
        val commitRelease = CountDownLatch(1)
        val commitReleasedInTime = AtomicBoolean(false)
        val fixture = UploadFixture(keyStore)
        fixture.uploadStore.onWriteUpload = { enabled, since, state ->
            commitThreads += Thread.currentThread().name
            if (!enabled) {
                commitEntered.countDown()
                commitReleasedInTime.set(commitRelease.await(5, TimeUnit.SECONDS))
            }
            settings.updateSourceScoreUpload(enabled, since, state)
        }
        val caller = Executors.newSingleThreadExecutor { Thread(it, "ui-caller-thread") }
        try {
            val enableReturned = CountDownLatch(1)
            val enableFuture = caller.submit<Job> {
                val job = fixture.control.setUploadEnabled(true)
                enableReturned.countDown()
                job
            }
            assertTrue(enableReturned.await(2, TimeUnit.SECONDS), "enable must return without waiting for the key store")
            assertTrue(keyEntered.await(5, TimeUnit.SECONDS), "key creation did not reach the barrier")
            keyRelease.countDown()
            val enableJob = enableFuture.get(5, TimeUnit.SECONDS)
            enableJob.join()
            assertTrue(uploadEnabled)
            assertFalse(keyStore.createTimedOut)

            val disableReturned = CountDownLatch(1)
            val disableFuture = caller.submit<Job> {
                val job = fixture.control.setUploadEnabled(false, withdraw = false)
                disableReturned.countDown()
                job
            }
            assertTrue(disableReturned.await(2, TimeUnit.SECONDS), "disable must return without waiting for commit")
            assertTrue(commitEntered.await(5, TimeUnit.SECONDS), "disable commit did not reach the barrier")
            commitRelease.countDown()
            val disableJob = disableFuture.get(5, TimeUnit.SECONDS)
            disableJob.join()
            assertTrue(commitReleasedInTime.get(), "the commit barrier timed out")
            assertFalse(uploadEnabled)

            assertTrue(keyStore.accessThreads.isNotEmpty(), "the key store must have been used")
            assertTrue(
                keyStore.accessThreads.none { it == "ui-caller-thread" },
                "key store ran on the caller thread: ${keyStore.accessThreads}",
            )
            assertTrue(commitThreads.isNotEmpty(), "the disable commit must have run")
            assertTrue(
                commitThreads.none { it == "ui-caller-thread" },
                "preference commit ran on the caller thread: $commitThreads",
            )
        } finally {
            caller.shutdownNow()
        }
    }

    @Test
    fun `a failed atomic disable commit keeps the key and does not notify the scheduler`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "upload is disabled in Pure")
        val fixture = UploadFixture()
        val today = SourceScoreDays.today(fixture.now)
        fixture.uploadStore.value = UploadState(uploadedDays = setOf(today - 1)).encode()
        uploadEnabled = true
        uploadSince = today - 1
        commitSucceeds = false
        fixture.control.setUploadEnabled(false, withdraw = true).join()
        assertTrue(uploadEnabled)
        assertEquals(today - 1, uploadSince)
        assertTrue(fixture.keyStore.state is SourceScoreUploadKeyState.Present)
        assertEquals(0, fixture.keyStore.deletions)
        assertEquals(setOf(today - 1), fixture.service.uploadState().uploadedDays)
        assertTrue(fixture.service.uploadState().withdrawDays.isEmpty())
        verify(exactly = 0) { scheduler.onUploadSwitched() }
    }

    @Test
    fun `preview does not hold the upload transition lock while metadata is in flight`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "upload is disabled in Pure")
        uploadEnabled = true
        uploadSince = 20_000L
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val previewService = mockk<SourceScoreService>(relaxed = true) {
            every { uploadAuthorizationGeneration() } returns 7L
            coEvery { previewNextUpload() } coAnswers {
                entered.complete(Unit)
                release.await()
                SourceScoreUploadPreview.Ready("""{"v":1}""")
            }
            coEvery { disableUpload(any()) } returns true
        }
        val previewControl = SourceScoreControl(
            settings = settings,
            service = previewService,
            ranker = SourceScoreRanker(previewService),
            recorder = recorder,
            scheduler = scheduler,
            scope = processScope,
        )
        val previewJob = launch(Dispatchers.Default) { previewControl.previewNextUpload() }
        entered.await()
        // Disabling must complete while the preview is still waiting for meta; it never acquires uploadOps.
        withTimeout(2_000) { previewControl.setUploadEnabled(false, withdraw = false).join() }
        assertFalse(uploadEnabled)
        release.complete(Unit)
        previewJob.join()
    }

    @Test
    fun `real preference commit failure rolls back memory before reporting upload disabled`() = runBlocking {
        assumeFalse(EditionProfile.isPure, "upload is disabled in Pure")
        mockkStatic(PreferenceManager::class)
        try {
            val fixture = AppSettingsRealPrefsFixture()
            val realSettings = fixture.newSettings()
            fixture.uploadPrefs.failCommit = true
            val keyStore = ControllableKeyStore(initial = null)
            val realService = SourceScoreService(
                probes = MemoryProbeDao(),
                scores = dao,
                api = api,
                stateStore = store,
                switches = { SourceScoreSwitches(download, adult, region, realSettings.isSourceScoreUploadEnabled) },
                uploadStateStore = object : SourceScoreStateStore {
                    override fun read(): String? = realSettings.sourceScoreUploadState
                    override fun write(value: String?): Boolean = realSettings.updateSourceScoreUploadState(value)
                    override fun writeUpload(enabled: Boolean, since: Long, state: String?): Boolean =
                        realSettings.updateSourceScoreUpload(enabled, since, state)
                },
                uploadSinceDay = { realSettings.sourceScoreUploadSince },
                uploadKeyStore = keyStore,
            )
            val realControl = SourceScoreControl(
                settings = realSettings,
                service = realService,
                ranker = SourceScoreRanker(realService),
                recorder = recorder,
                scheduler = scheduler,
                scope = processScope,
            )
            realControl.setUploadEnabled(true).join()
            assertFalse(realSettings.isSourceScoreUploadEnabled, "AOSP mutated memory before commit failed; it must be restored")
            assertEquals(0L, realSettings.sourceScoreUploadSince)
            assertNull(realSettings.sourceScoreUploadState)
            assertEquals(SourceScoreUploadKeyState.NotFound, keyStore.state)
            verify(exactly = 0) { scheduler.onUploadSwitched() }
        } finally {
            unmockkStatic(PreferenceManager::class)
        }
    }

    private companion object {
        const val MINUTE_MILLIS = 60 * 1000L
        const val HOUR_MILLIS = 60 * MINUTE_MILLIS
        const val DAY_MILLIS = 24 * HOUR_MILLIS
    }
}
