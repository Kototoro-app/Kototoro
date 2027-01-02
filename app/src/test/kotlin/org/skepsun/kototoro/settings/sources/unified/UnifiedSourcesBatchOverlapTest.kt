package org.skepsun.kototoro.settings.sources.unified

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.lnreader.LNReaderPluginInfo
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.explore.data.SourceDiscovery
import org.skepsun.kototoro.extensions.install.ExtensionInstallDownloadState
import org.skepsun.kototoro.extensions.install.ExtensionInstallMode
import org.skepsun.kototoro.extensions.install.ExtensionInstallResult
import org.skepsun.kototoro.extensions.install.ExtensionInstallService
import org.skepsun.kototoro.extensions.install.SystemInstallerFixture
import org.skepsun.kototoro.extensions.install.SystemPackageInstallSession
import org.skepsun.kototoro.extensions.repo.ExternalExtensionRepoRepository
import org.skepsun.kototoro.extensions.repo.ExternalExtensionType
import org.skepsun.kototoro.extensions.repo.InstalledExtensionSignatureValidator
import org.skepsun.kototoro.extensions.repo.RepoAvailableExtension
import org.skepsun.kototoro.extensions.runtime.ExternalExtensionReloadGate

/**
 * "Update all" while one of its packages is also being updated on its own. The queue is A, B, C; the user starts B
 * separately while the batch installs A, and each test puts B in one phase before A lets the queue reach it.
 *
 * Every install waits for the test to finish it, and [freezePage] holds back page rebuilds. A real page lags the
 * install service in the same way: rebuilds are coalesced, and they stop while the page is in the background.
 * System installs run through the real installer, which has room for a single session.
 */
class UnifiedSourcesBatchOverlapTest {

    private lateinit var main: ExecutorCoroutineDispatcher
    private val collectors = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val viewModelStore = ViewModelStore()
    private lateinit var viewModel: UnifiedSourcesViewModel
    private val events = MutableStateFlow<List<UnifiedSourcesEvent>>(emptyList())

    private val systemInstaller = SystemInstallerFixture()
    private val sessions = ConcurrentHashMap<String, SystemPackageInstallSession>()
    private val waitingForInstaller = MutableStateFlow<Set<String>>(emptySet())

    private val installJobs = ConcurrentHashMap<String, Job>()
    private val installCalls = MutableStateFlow<List<String>>(emptyList())
    private val cancelledDownloads = MutableStateFlow<List<String>>(emptyList())
    private val downloads = MutableStateFlow<Map<String, ExtensionInstallDownloadState>>(emptyMap())
    private val installing = MutableStateFlow<Set<String>>(emptySet())
    private var startGate = CompletableDeferred(Unit)
    private val downloadGates = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val installGates = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    private val catalog = MutableStateFlow(UnifiedSourceCatalogState())
    private val repoVersions = ConcurrentHashMap<String, Long>()
    private val catalogSeedClass =
        Class.forName("org.skepsun.kototoro.settings.sources.unified.UnifiedCatalogSeedCache")
    private val pageGate = MutableStateFlow(CountDownLatch(0))

    /** Mirrors the real service: both maps cover the download, only [installing] the rest, neither the installer. */
    private val installService = mockk<ExtensionInstallService>(relaxed = true) {
        every { downloadStates } returns downloads
        every { installing } returns this@UnifiedSourcesBatchOverlapTest.installing
        every { cancelDownload(any()) } answers {
            val pkg = firstArg<String>()
            cancelledDownloads.update { it + pkg }
            if (pkg in downloads.value) gate(downloadGates, pkg).completeExceptionally(CancellationException("cancel"))
        }
        coEvery { awaitSystemInstaller(any()) } coAnswers {
            val session = firstArg<SystemPackageInstallSession>()
            val pkg = sessions.entries.single { it.value === session }.key
            waitingForInstaller.update { it + pkg }
            try {
                systemInstaller.installer.awaitTurn(session)
            } finally {
                waitingForInstaller.update { it - pkg }
            }
        }
        coEvery { install(any(), any()) } coAnswers {
            val pkg = firstArg<RepoAvailableExtension>().pkgName
            startGate.await()
            this@UnifiedSourcesBatchOverlapTest.installing.update { it + pkg }
            downloads.update { it + (pkg to ExtensionInstallDownloadState(pkg, 0L, -1L)) }
            installJobs[pkg] = currentCoroutineContext().job
            installCalls.update { it + pkg }
            try {
                try {
                    gate(downloadGates, pkg).await()
                } finally {
                    downloads.update { it - pkg }
                }
                if (secondArg<ExtensionInstallMode>() == ExtensionInstallMode.SYSTEM) {
                    val session = systemInstaller.createSession(pkg)
                    sessions[pkg] = session
                    ExtensionInstallResult.RequiresInstaller(session)
                } else {
                    gate(installGates, pkg).await()
                    ExtensionInstallResult.Completed
                }
            } finally {
                this@UnifiedSourcesBatchOverlapTest.installing.update { it - pkg }
            }
        }
    }

    @BeforeEach
    fun setUp() {
        main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(main)
        clearCatalogSeed()
    }

    @AfterEach
    fun tearDown() {
        try {
            pageGate.value.countDown()
            // Clears the ViewModel like a closed page does, so that a batch a failed test left behind releases the
            // process-wide reload gate.
            viewModelStore.clear()
            runBlocking {
                withTimeout(WAIT_MS) {
                    if (::viewModel.isInitialized) viewModel.viewModelScope.coroutineContext[Job]?.join()
                    collectors.coroutineContext[Job]?.cancelAndJoin()
                    ExternalExtensionReloadGate.awaitOpen()
                }
            }
        } finally {
            clearCatalogSeed()
            systemInstaller.close()
            Dispatchers.resetMain()
            main.close()
        }
    }

    @Test
    fun `queue goes on when its next package is still downloading on its own`() = runTestBody {
        startBatchThenUpdateBAlone()

        finishInstall(A)
        installAndEndWith(C)

        assertTrue(B in downloads.value, "the separate update of B must be left running")
        finishInstall(B)
        assertInstalledOnce(A, B, C)
        assertEquals(emptyList<String>(), cancelledDownloads.value)
    }

    @Test
    fun `queue goes on when its next package is past its download but still installing`() = runTestBody {
        startBatchThenUpdateBAlone()
        gate(downloadGates, B).complete(Unit)
        downloads.await("B downloaded") { B !in it }
        assertTrue(B in installing.value)

        finishInstall(A)
        installAndEndWith(C)

        finishInstall(B)
        assertInstalledOnce(A, B, C)
    }

    @Test
    fun `queue passes over a package with an open system installer`() = runTestBody(system = setOf(B)) {
        startBatchThenUpdateBAlone()
        openInstallerOfB()

        finishInstall(A)
        installAndEndWith(C)

        systemInstaller.reportInstalled(B)
        awaitInstalledMessage()
        assertInstalledOnce(A, B, C)
    }

    @Test
    fun `system install of the queue waits for the one the user started`() = runTestBody(system = setOf(B, C)) {
        startBatchThenUpdateBAlone()
        openInstallerOfB()

        finishInstall(A)
        awaitInstallOf(C)
        gate(downloadGates, C).complete(Unit)
        awaitCAtInstaller()
        assertFalse(sessions.getValue(B).isClosed(), "C must not take the installer from B")
        assertEquals(1, openedInstallers(events.value))

        systemInstaller.reportInstalled(B)
        awaitInstalledMessage()
        assertEquals(1, openedInstallers(events.value), "B still shows its installer")
        systemInstaller.installer.onInstallerActivityReturned(TASK)
        events.await("installer of C") { openedInstallers(it) == 2 }
        assertTrue(viewModel.updateAllInProgress.value)
        systemInstaller.reportInstalled(C)
        awaitBatchEnd()

        assertInstalledOnce(A, B, C)
        assertFalse(UnifiedSourcesEvent.Message("${R.string.canceled}") in events.value, "${events.value}")
    }

    @Test
    fun `batch can be cancelled while it waits for the system installer`() = runTestBody(system = setOf(B, C)) {
        startBatchThenUpdateBAlone()
        openInstallerOfB()
        finishInstall(A)
        awaitInstallOf(C)
        gate(downloadGates, C).complete(Unit)
        awaitCAtInstaller()

        viewModel.onUpdateAllPackagesAction()

        assertFalse(viewModel.updateAllInProgress.value)
        viewModel.claimedPackages.await("C given up") { C !in it }
        assertTrue(sessions.getValue(C).isClosed())
        assertFalse(sessions.getValue(B).isClosed())
        ExternalExtensionReloadGate.awaitOpen()

        systemInstaller.reportInstalled(B)
        awaitInstalledMessage()
        assertEquals(1, openedInstallers(events.value), "the installer of C must not open any more")
        assertInstalledOnce(A, B, C)
    }

    @Test
    fun `install left over from a cancelled batch does not move the next batch`() = runTestBody(system = setOf(A)) {
        freezePage()
        viewModel.onUpdateAllPackagesAction()
        awaitInstallOf(A)
        val viewModelJobs = viewModel.viewModelScope.coroutineContext.job.children.toSet()
        gate(downloadGates, A).complete(Unit)
        events.await("installer of A") { openedInstallers(it) == 1 }

        viewModel.onUpdateAllPackagesAction()
        assertFalse(viewModel.updateAllInProgress.value)
        viewModel.onUpdateAllPackagesAction()
        awaitInstallOf(B)
        systemInstaller.reportInstalled(A)
        awaitInstalledMessage()

        // That job ends by moving its batch on, which claims the next package at once.
        val installOfA = installJobs.getValue(A)
        assertTrue(installOfA in viewModelJobs)
        withTimeout(WAIT_MS) { installOfA.join() }
        assertFalse(C in viewModel.claimedPackages.first(), "B is still being installed")
        assertTrue(viewModel.updateAllInProgress.value)
        finishInstall(B)
        installAndEndWith(C)
        assertInstalledOnce(A, B, C)
    }

    @Test
    fun `restarted batch leaves a package the cancelled one still installs alone`() =
        runTestBody(packages = listOf(A), system = setOf(A)) {
            freezePage()
            viewModel.onUpdateAllPackagesAction()
            awaitInstallOf(A)
            gate(downloadGates, A).complete(Unit)
            events.await("installer of A") { openedInstallers(it) == 1 }

            viewModel.onUpdateAllPackagesAction()
            viewModel.onUpdateAllPackagesAction()
            awaitBatchEnd()

            assertFalse(sessions.getValue(A).isClosed())
            systemInstaller.reportInstalled(A)
            awaitInstalledMessage()
            assertInstalledOnce(A)
        }

    @Test
    fun `queue does not install a package again that just finished on its own`() = runTestBody {
        startBatchThenUpdateBAlone()
        finishInstall(B)
        // The update of B is complete, but the page still lists it.
        awaitInstalledMessage()

        finishInstall(A)
        installAndEndWith(C)

        assertInstalledOnce(A, B, C)
    }

    @Test
    fun `queue passes over a package the page already shows as installing`() = runTestBody {
        viewModel.onUpdateAllPackagesAction()
        awaitInstallOf(A)
        viewModel.installPackage(idOf(B))
        awaitInstallOf(B)
        awaitUpdates(C)

        finishInstall(A)
        installAndEndWith(C)

        finishInstall(B)
        assertInstalledOnce(A, B, C)
    }

    @Test
    fun `updating the package the queue is just starting does not install it twice`() = runTestBody {
        startGate = CompletableDeferred()
        viewModel.onUpdateAllPackagesAction()
        viewModel.installPackage(idOf(A))
        startGate.complete(Unit)

        listOf(A, B, C).forEach(::finishInstall)
        awaitBatchEnd()
        assertInstalledOnce(A, B, C)
    }

    @Test
    fun `batch of only a package that is already updating ends at once`() = runTestBody(packages = listOf(B)) {
        freezePage()
        viewModel.installPackage(idOf(B))
        awaitInstallOf(B)

        viewModel.onUpdateAllPackagesAction()
        awaitBatchEnd()

        finishInstall(B)
        assertInstalledOnce(B)
    }

    @Test
    fun `queue passes over thousands of packages in a row`() {
        val busy = List(5_000) { "eu.kanade.tachiyomi.extension.en.b%04d".format(it) }
        runTestBody(packages = listOf(A) + busy + C) {
            freezePage()
            installing.value = busy.toSet()
            viewModel.onUpdateAllPackagesAction()
            awaitInstallOf(A)

            finishInstall(A)
            installAndEndWith(C)

            assertInstalledOnce(A, C)
        }
    }

    @Test
    fun `queue goes on after a failed update and reports it`() = runTestBody {
        startBatchThenUpdateBAlone()

        gate(downloadGates, A).completeExceptionally(IOException("no network"))
        installAndEndWith(C)

        events.await("failure of A") { list -> list.count { it is UnifiedSourcesEvent.InstallFailed } == 1 }
        finishInstall(B)
        assertInstalledOnce(A, B, C)
    }

    @Test
    fun `queue goes on when the user dismisses the system installer`() = runTestBody(system = setOf(A)) {
        startBatchThenUpdateBAlone()

        gate(downloadGates, A).complete(Unit)
        events.await("installer of A") { openedInstallers(it) == 1 }
        sessions.getValue(A).cancel()
        installAndEndWith(C)

        finishInstall(B)
        assertInstalledOnce(A, B, C)
    }

    @Test
    fun `cancelling the batch after a skipped package stops it and keeps the separate update`() = runTestBody {
        startBatchThenUpdateBAlone()
        finishInstall(A)
        awaitInstallOf(C)

        viewModel.onUpdateAllPackagesAction()

        assertFalse(viewModel.updateAllInProgress.value)
        assertEquals(listOf(C), cancelledDownloads.value)
        assertTrue(B in installing.value)
        finishInstall(B)
        assertInstalledOnce(A, B, C)
    }

    @Test
    fun `closing the page during a batch releases the reload gate`() = runTestBody {
        viewModel.onUpdateAllPackagesAction()
        awaitInstallOf(A)
        // Undispatched, it returns only after having found the gate open or closed.
        val gateOpened = collectors.launch(start = CoroutineStart.UNDISPATCHED) {
            ExternalExtensionReloadGate.awaitOpen()
        }
        assertTrue(gateOpened.isActive)

        viewModelStore.clear()

        withTimeout(WAIT_MS) { gateOpened.join() }
        assertFalse(viewModel.updateAllInProgress.value)
    }

    @Test
    fun `package updated on its own can be updated again once the page has caught up`() = runTestBody {
        viewModel.installPackage(idOf(B))
        awaitInstallOf(B)
        finishInstall(B)
        publishInstalled(A to 1L, B to 2L, C to 1L)
        awaitUpdates(A, C)
        viewModel.claimedPackages.await("page caught up with B") { it.isEmpty() }

        // Removing the new copy brings the old version back.
        publishInstalled(A to 1L, B to 1L, C to 1L)
        awaitUpdates(A, B, C)
        finishInstall(A)
        finishInstall(C)
        viewModel.onUpdateAllPackagesAction()
        awaitBatchEnd()

        assertInstalledOnce(A, B, B, C)
    }

    @Test
    fun `newer version offered meanwhile does not keep an updated package blocked`() = runTestBody {
        viewModel.installPackage(idOf(B))
        awaitInstallOf(B)
        repoVersions[B] = 3L
        finishInstall(B)
        publishInstalled(A to 1L, B to 2L, C to 1L)
        viewModel.uiState.await("version 3 of B") { state ->
            (state as? UnifiedSourcesUiState.Ready)?.allPackages.orEmpty().any {
                it.packageName == B && it.versionCode == 3L && it.state == UnifiedSourcePackageState.UPDATE_AVAILABLE
            }
        }

        viewModel.claimedPackages.await("B free again") { it.isEmpty() }
    }

    @Test
    fun `queue goes past updates it cannot install itself`() {
        assumeFalse(EditionProfile.isPure, "Pure offers no LNReader plugins")
        runTestBody(lnReaderUpdate = true) {
            viewModel.onUpdateAllPackagesAction()
            listOf(A, B, C).forEach {
                awaitInstallOf(it)
                finishInstall(it)
            }
            awaitBatchEnd()
            assertInstalledOnce(A, B, C)
        }
    }

    // ---- harness ---------------------------------------------------------------------------

    private fun runTestBody(
        packages: List<String> = listOf(A, B, C),
        system: Set<String> = emptySet(),
        lnReaderUpdate: Boolean = false,
        body: suspend () -> Unit,
    ) = runBlocking {
        val plugins = if (lnReaderUpdate) listOf(LN_PLUGIN) else emptyList()
        catalog.value = UnifiedSourceCatalogState(
            packages = packages.map { installed(UnifiedSourceKind.MIHON, it, 1, it in system) } +
                plugins.map { installed(UnifiedSourceKind.LNREADER, it, 1, false) },
        )
        if (lnReaderUpdate) seedLnReaderUpdate(packages)
        viewModel = createViewModel(packages)
        viewModelStore.put("page", viewModel)
        val subscribed = CompletableDeferred<Unit>()
        collectors.launch { viewModel.uiState.collect {} }
        collectors.launch {
            viewModel.events
                .onSubscription { subscribed.complete(Unit) }
                .collect { event ->
                    // What the activity does when it opens the installer.
                    if (event is UnifiedSourcesEvent.StartInstall) {
                        systemInstaller.installer.onInstallerOpened(event.intent, TASK)
                    }
                    events.update { it + event }
                }
        }
        withTimeout(WAIT_MS) { subscribed.await() }
        awaitUpdates(*(packages + plugins).toTypedArray())
        body()
    }

    /** The batch is installing A, the user started B, and the page has not caught up with B yet. */
    private suspend fun startBatchThenUpdateBAlone() {
        freezePage()
        viewModel.onUpdateAllPackagesAction()
        awaitInstallOf(A)
        viewModel.installPackage(idOf(B))
        awaitInstallOf(B)
        assertTrue(B in viewModel.uiState.value.updates(), "the page must still list B as an update")
    }

    /** Every rebuild asks the signature validator, which waits here until the test ends. */
    private fun freezePage() {
        pageGate.value = CountDownLatch(1)
    }

    private fun finishInstall(pkg: String) {
        listOf(downloadGates, installGates).forEach { gate(it, pkg).complete(Unit) }
    }

    private suspend fun awaitInstallOf(pkg: String) = installCalls.await("install of $pkg") { pkg in it }

    private suspend fun awaitBatchEnd() = viewModel.updateAllInProgress.await("batch end") { !it }

    private suspend fun awaitUpdates(vararg packages: String) =
        viewModel.uiState.await("updates ${packages.toList()}") { it.updates() == packages.toSet() }

    private suspend fun <T> Flow<T>.await(what: String, condition: suspend (T) -> Boolean) {
        withTimeoutOrNull(WAIT_MS) { first(condition) }
            ?: throw AssertionError("timed out waiting for $what; installs=${installCalls.value}")
    }

    private fun assertInstalledOnce(vararg packages: String) =
        assertEquals(packages.sorted(), installCalls.value.sorted(), "every package is installed exactly once")

    private suspend fun installAndEndWith(pkg: String) {
        awaitInstallOf(pkg)
        finishInstall(pkg)
        awaitBatchEnd()
    }

    private suspend fun openInstallerOfB() {
        gate(downloadGates, B).complete(Unit)
        // The service is done with B once the installer has it, so neither of its maps lists B any more.
        events.await("installer of B") { openedInstallers(it) == 1 }
        installing.await("B handed over") { B !in it }
    }

    /** C has either queued up behind B or, wrongly, opened its installer. */
    private suspend fun awaitCAtInstaller() = combine(waitingForInstaller, events) { waiting, list ->
        C in waiting || openedInstallers(list) > 1
    }.await("C at the installer") { it }

    private fun openedInstallers(events: List<UnifiedSourcesEvent>) =
        events.count { it is UnifiedSourcesEvent.StartInstall }

    /** Only packages installed outside a running batch report this. */
    private suspend fun awaitInstalledMessage() = events.await("installed message") {
        UnifiedSourcesEvent.Message("${R.string.unified_sources_package_installed}") in it
    }

    private fun gate(gates: ConcurrentHashMap<String, CompletableDeferred<Unit>>, pkg: String) =
        gates.computeIfAbsent(pkg) { CompletableDeferred() }

    private fun UnifiedSourcesUiState.updates(): Set<String> = (this as? UnifiedSourcesUiState.Ready)
        ?.allPackages
        .orEmpty()
        .filter { it.state == UnifiedSourcePackageState.UPDATE_AVAILABLE }
        .mapNotNullTo(HashSet()) { it.packageName }

    private fun idOf(pkg: String) = "package:MIHON:$pkg"

    private fun publishInstalled(vararg versions: Pair<String, Long>) {
        catalog.value = UnifiedSourceCatalogState(
            packages = versions.map { (pkg, version) -> installed(UnifiedSourceKind.MIHON, pkg, version, false) },
        )
    }

    /** The silent catalog seed is cached per process; keep other tests' packages out, and these ones in. */
    private fun clearCatalogSeed() {
        catalogSeedClass.getDeclaredField("snapshot").apply { isAccessible = true }.set(null, null)
    }

    /** Offers the plugin through that cache: its index cannot be parsed here, where org.json is only a stub. */
    private fun seedLnReaderUpdate(packages: List<String>) {
        val plugin = LNReaderPluginInfo(LN_PLUGIN, LN_PLUGIN, "", "en", "2.0.0", "https://example.test/plugin.js", "")
        val cache = catalogSeedClass.getDeclaredField("INSTANCE").apply { isAccessible = true }.get(null)
        catalogSeedClass.getDeclaredMethod("store", List::class.java, List::class.java, List::class.java)
            .apply { isAccessible = true }
            .invoke(
                cache,
                packages.map(::repoEntry),
                listOf(LnReaderAvailablePlugin(plugin, "https://example.test/index.json", "Example")),
                emptyList<UnifiedSourcePackageItem>(),
            )
    }

    private fun createViewModel(packages: List<String>): UnifiedSourcesViewModel {
        val context = mockk<Context>(relaxed = true) {
            every { getString(any()) } answers { firstArg<Int>().toString() }
            every { getString(any(), *anyVararg()) } answers { firstArg<Int>().toString() }
        }
        val settings = mockk<AppSettings>(relaxed = true) {
            every { observeChanges() } returns emptyFlow()
            every { extensionLanguages } returns setOf("en")
            every { isStrictExtensionLanguageFilter } returns false
            every { lnReaderRepoUrls } returns emptySet()
            every { legadoRepoUrls } returns emptySet()
            every { tvBoxRepoUrls } returns emptySet()
            every { isSideloadSystemApkUpdatesEnabled } returns false
        }
        val repoRepository = mockk<ExternalExtensionRepoRepository>(relaxed = true) {
            ExternalExtensionType.entries.forEach { type ->
                coEvery { getCatalogExtensions(type) } answers {
                    if (type == ExternalExtensionType.MIHON) packages.map(::repoEntry) else emptyList()
                }
            }
        }
        val database = mockk<MangaDatabase>(relaxed = true) {
            every { getSourceOriginsDao().observeAll() } returns flowOf(emptyList())
            every { getMangaDao().observeExtensionSourcesReferencedByUserState() } returns flowOf(emptyList())
        }
        return UnifiedSourcesViewModel(
            appContext = context,
            catalogRepository = mockk(relaxed = true) { every { observeState() } returns catalog },
            contentSourcesRepository = mockk(relaxed = true) {
                // The page state is combined with this flow, and a relaxed mock's flow never emits.
                every { observeDiscovery() } returns flowOf(SourceDiscovery())
            },
            sourceAvailabilityRepository = mockk(relaxed = true),
            packageRemovalCleanup = mockk(relaxed = true),
            jsonSourceManager = mockk(relaxed = true) { every { observeAllJsonSources() } returns flowOf(emptyList()) },
            legadoHttpClient = mockk(relaxed = true),
            okHttpClient = mockk(relaxed = true),
            extensionRepoRepository = repoRepository,
            installService = installService,
            signatureValidator = mockk<InstalledExtensionSignatureValidator>(relaxed = true) {
                every { isTrusted(any(), any()) } answers {
                    pageGate.value.await()
                    true
                }
            },
            settings = settings,
            mihonExtensionManager = mockk(relaxed = true),
            aniyomiExtensionManager = mockk(relaxed = true),
            ireaderExtensionManager = mockk(relaxed = true),
            tsundokuExtensionManager = mockk(relaxed = true),
            cloudstreamRuntimeManager = mockk(relaxed = true),
            database = database,
            mirrorRepository = mockk(relaxed = true),
            savedStateHandle = SavedStateHandle(),
        )
    }

    private fun installed(
        kind: UnifiedSourceKind,
        packageName: String,
        versionCode: Long,
        isSystem: Boolean,
    ) = UnifiedSourcePackageItem(
        id = "package:${kind.name}:$packageName",
        kind = kind,
        name = packageName,
        packageName = packageName,
        repositoryId = null,
        repositoryName = null,
        versionName = "$versionCode.0.0",
        versionCode = versionCode,
        language = "en",
        isInstalled = true,
        isNsfw = false,
        sourceCount = 1,
        sourceNames = listOf(packageName),
        installedVersionName = "$versionCode.0.0",
        installLocation = if (isSystem) {
            UnifiedSourcePackageInstallLocation.SYSTEM
        } else {
            UnifiedSourcePackageInstallLocation.LOCAL_APK
        },
    )

    private fun repoEntry(packageName: String) = RepoAvailableExtension(
        type = ExternalExtensionType.MIHON,
        name = packageName,
        pkgName = packageName,
        versionName = "2.0.0",
        versionCode = repoVersions[packageName] ?: 2L,
        libVersion = 1.4,
        lang = "en",
        isNsfw = false,
        sourceNames = listOf(packageName),
        archiveName = "$packageName.apk",
        archiveUrl = null,
        iconUrl = "",
        repoUrl = "https://example.test/repo",
        repoName = "Example",
        signatureHash = "aa",
        isCompatible = true,
    )

    private companion object {
        const val WAIT_MS = 5_000L
        const val TASK = 1

        const val A = "eu.kanade.tachiyomi.extension.en.a"
        const val B = "eu.kanade.tachiyomi.extension.en.b"
        const val C = "eu.kanade.tachiyomi.extension.en.c"
        const val LN_PLUGIN = "plugin"
    }
}
