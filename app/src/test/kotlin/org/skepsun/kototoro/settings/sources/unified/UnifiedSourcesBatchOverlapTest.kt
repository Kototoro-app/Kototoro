package org.skepsun.kototoro.settings.sources.unified

import android.content.Context
import android.content.Intent
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.unmockkConstructor
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.update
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
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.lnreader.LNReaderPluginInfo
import org.skepsun.kototoro.core.lnreader.LNReaderRepository
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.extensions.install.ExtensionInstallDownloadState
import org.skepsun.kototoro.extensions.install.ExtensionInstallMode
import org.skepsun.kototoro.extensions.install.ExtensionInstallResult
import org.skepsun.kototoro.extensions.install.ExtensionInstallService
import org.skepsun.kototoro.extensions.install.SystemPackageInstallSession
import org.skepsun.kototoro.extensions.repo.ExternalExtensionRepoRepository
import org.skepsun.kototoro.extensions.repo.ExternalExtensionType
import org.skepsun.kototoro.extensions.repo.InstalledExtensionSignatureValidator
import org.skepsun.kototoro.extensions.repo.RepoAvailableExtension

/**
 * "Update all" while one of its packages is also being updated on its own. The queue is A, B, C; the user starts B
 * separately while the batch installs A, and each test puts B in one phase before A lets the queue reach it.
 *
 * Every install waits for the test to finish it, and [freezePage] holds back page rebuilds. A real page lags the
 * install service in the same way: rebuilds are coalesced, and they stop while the page is in the background.
 */
class UnifiedSourcesBatchOverlapTest {

    private lateinit var main: ExecutorCoroutineDispatcher
    private val collectors = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var viewModel: UnifiedSourcesViewModel
    private val events = MutableStateFlow<List<UnifiedSourcesEvent>>(emptyList())

    private val installCalls = MutableStateFlow<List<String>>(emptyList())
    private val cancelledDownloads = MutableStateFlow<List<String>>(emptyList())
    private val downloads = MutableStateFlow<Map<String, ExtensionInstallDownloadState>>(emptyMap())
    private val installing = MutableStateFlow<Set<String>>(emptySet())
    private var startGate = CompletableDeferred(Unit)
    private val downloadGates = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val installGates = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val installerGates = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    private val catalog = MutableStateFlow(UnifiedSourceCatalogState())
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
        coEvery { install(any(), any()) } coAnswers {
            val pkg = firstArg<RepoAvailableExtension>().pkgName
            startGate.await()
            this@UnifiedSourcesBatchOverlapTest.installing.update { it + pkg }
            downloads.update { it + (pkg to ExtensionInstallDownloadState(pkg, 0L, -1L)) }
            installCalls.update { it + pkg }
            try {
                try {
                    gate(downloadGates, pkg).await()
                } finally {
                    downloads.update { it - pkg }
                }
                if (secondArg<ExtensionInstallMode>() == ExtensionInstallMode.SYSTEM) {
                    ExtensionInstallResult.RequiresInstaller(session(pkg))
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
        pageGate.value.countDown()
        runBlocking {
            withTimeout(WAIT_MS) {
                if (::viewModel.isInitialized) {
                    viewModel.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
                }
                collectors.coroutineContext[Job]?.cancelAndJoin()
            }
        }
        clearCatalogSeed()
        unmockkConstructor(LNReaderRepository::class)
        Dispatchers.resetMain()
        main.close()
    }

    @Test
    fun `queue goes on when its next package is still downloading on its own`() = runTestBody {
        startBatchThenUpdateBAlone()

        finishInstall(A)
        awaitInstallOf(C)
        finishInstall(C)
        awaitBatchEnd()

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
        awaitInstallOf(C)
        finishInstall(C)
        awaitBatchEnd()

        finishInstall(B)
        assertInstalledOnce(A, B, C)
    }

    @Test
    fun `queue does not start a package again while its system installer is open`() = runTestBody(sideload = false) {
        startBatchThenUpdateBAlone()
        gate(downloadGates, B).complete(Unit)
        // The service is done with B once the installer has it, so neither of its maps lists B any more.
        installing.await("B handed to the installer") { B !in it }

        finishInstall(A)
        awaitInstallOf(C)
        finishInstall(C)
        awaitBatchEnd()

        finishInstall(B)
        assertInstalledOnce(A, B, C)
    }

    @Test
    fun `queue does not install a package again that just finished on its own`() = runTestBody {
        startBatchThenUpdateBAlone()
        finishInstall(B)
        installing.await("B finished") { B !in it }
        // B's own "installed" message: its update is complete, but the page still lists it.
        events.await("message for B") { list -> list.any { it is UnifiedSourcesEvent.Message } }

        finishInstall(A)
        awaitInstallOf(C)
        finishInstall(C)
        awaitBatchEnd()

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
        awaitInstallOf(C)
        finishInstall(C)
        awaitBatchEnd()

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
    fun `batch started with only a package that is already updating ends at once`() = runTestBody(packages = listOf(B)) {
        freezePage()
        viewModel.installPackage(idOf(B))
        awaitInstallOf(B)

        viewModel.onUpdateAllPackagesAction()
        awaitBatchEnd()

        finishInstall(B)
        assertInstalledOnce(B)
    }

    @Test
    fun `queue goes on after a failed update and reports it`() = runTestBody {
        startBatchThenUpdateBAlone()

        gate(downloadGates, A).completeExceptionally(IOException("no network"))
        awaitInstallOf(C)
        finishInstall(C)
        awaitBatchEnd()

        events.await("failure of A") { list -> list.count { it is UnifiedSourcesEvent.InstallFailed } == 1 }
        finishInstall(B)
        assertInstalledOnce(A, B, C)
    }

    @Test
    fun `queue goes on when the user dismisses the system installer`() = runTestBody(sideload = false) {
        startBatchThenUpdateBAlone()

        gate(downloadGates, A).complete(Unit)
        gate(installerGates, A).completeExceptionally(CancellationException("dismissed"))
        awaitInstallOf(C)
        finishInstall(C)
        awaitBatchEnd()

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
    fun `package updated on its own can be updated again once the page has caught up`() = runTestBody {
        viewModel.installPackage(idOf(B))
        awaitInstallOf(B)
        finishInstall(B)
        publishInstalled(A to 1L, B to 2L, C to 1L)
        awaitUpdates(A, C)

        // Removing the new copy brings the old version back.
        publishInstalled(A to 1L, B to 1L, C to 1L)
        awaitUpdates(A, B, C)
        finishInstall(A)
        viewModel.onUpdateAllPackagesAction()

        installCalls.await("second update of B") { calls -> calls.count { it == B } == 2 }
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
        sideload: Boolean = true,
        packages: List<String> = listOf(A, B, C),
        lnReaderUpdate: Boolean = false,
        body: suspend () -> Unit,
    ) = runBlocking {
        val plugins = if (lnReaderUpdate) listOf(LN_PLUGIN) else emptyList()
        catalog.value = UnifiedSourceCatalogState(
            packages = packages.map { installed(UnifiedSourceKind.MIHON, it, 1) } +
                plugins.map { installed(UnifiedSourceKind.LNREADER, it, 1) },
        )
        viewModel = createViewModel(packages.map(::repoEntry), sideload, lnReaderUpdate)
        val subscribed = CompletableDeferred<Unit>()
        collectors.launch { viewModel.uiState.collect {} }
        collectors.launch {
            viewModel.events.onSubscription { subscribed.complete(Unit) }.collect { event -> events.update { it + event } }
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
        listOf(downloadGates, installGates, installerGates).forEach { gate(it, pkg).complete(Unit) }
    }

    private suspend fun awaitInstallOf(pkg: String) = installCalls.await("install of $pkg") { pkg in it }

    private suspend fun awaitBatchEnd() = viewModel.updateAllInProgress.await("batch end") { !it }

    private suspend fun awaitUpdates(vararg packages: String) =
        viewModel.uiState.await("updates ${packages.toList()}") { it.updates() == packages.toSet() }

    private suspend fun <T> StateFlow<T>.await(what: String, condition: (T) -> Boolean) {
        withTimeoutOrNull(WAIT_MS) { first(condition) }
            ?: throw AssertionError("timed out waiting for $what; installs=${installCalls.value} value=$value")
    }

    private fun assertInstalledOnce(vararg packages: String) =
        assertEquals(packages.sorted(), installCalls.value.sorted(), "every package is installed exactly once")

    private fun session(pkg: String) = mockk<SystemPackageInstallSession> {
        coEvery { awaitUserAction() } returns mockk<Intent>()
        coEvery { awaitCompletion() } coAnswers { gate(installerGates, pkg).await() }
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
            packages = versions.map { (pkg, version) -> installed(UnifiedSourceKind.MIHON, pkg, version) },
        )
    }

    /** The silent catalog seed is cached per process; keep other tests' packages out, and these ones in. */
    private fun clearCatalogSeed() {
        Class.forName("org.skepsun.kototoro.settings.sources.unified.UnifiedCatalogSeedCache")
            .getDeclaredField("snapshot")
            .apply { isAccessible = true }
            .set(null, null)
    }

    private fun createViewModel(
        available: List<RepoAvailableExtension>,
        sideload: Boolean,
        lnReaderUpdate: Boolean,
    ): UnifiedSourcesViewModel {
        val context = mockk<Context>(relaxed = true) {
            every { getString(any()) } returns "message"
            every { getString(any(), *anyVararg()) } returns "message"
        }
        val settings = mockk<AppSettings>(relaxed = true) {
            every { observeChanges() } returns emptyFlow()
            every { extensionLanguages } returns setOf("en")
            every { isStrictExtensionLanguageFilter } returns false
            every { lnReaderRepoUrls } returns if (lnReaderUpdate) setOf("https://example.test/index.json") else emptySet()
            every { legadoRepoUrls } returns emptySet()
            every { tvBoxRepoUrls } returns emptySet()
            every { isSideloadSystemApkUpdatesEnabled } returns sideload
        }
        val repoRepository = mockk<ExternalExtensionRepoRepository>(relaxed = true) {
            ExternalExtensionType.entries.forEach { type ->
                coEvery { getCatalogExtensions(type) } returns available.filter { it.type == type }
            }
        }
        val database = mockk<MangaDatabase>(relaxed = true) {
            every { getSourceOriginsDao().observeAll() } returns flowOf(emptyList())
            every { getMangaDao().observeExtensionSourcesReferencedByUserState() } returns flowOf(emptyList())
        }
        if (lnReaderUpdate) {
            // The ViewModel builds its own repository, and org.json is only a stub here.
            mockkConstructor(LNReaderRepository::class)
            coEvery { anyConstructed<LNReaderRepository>().fetchPluginIndex(any()) } returns
                Result.success(listOf(LNReaderPluginInfo(LN_PLUGIN, LN_PLUGIN, "", "en", "2.0.0", "https://x", "")))
        }
        return UnifiedSourcesViewModel(
            appContext = context,
            catalogRepository = mockk(relaxed = true) { every { observeState() } returns catalog },
            contentSourcesRepository = mockk(relaxed = true),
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

    private fun installed(kind: UnifiedSourceKind, packageName: String, versionCode: Long) = UnifiedSourcePackageItem(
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
        installLocation = UnifiedSourcePackageInstallLocation.SYSTEM,
    )

    private fun repoEntry(packageName: String) = RepoAvailableExtension(
        type = ExternalExtensionType.MIHON,
        name = packageName,
        pkgName = packageName,
        versionName = "2.0.0",
        versionCode = 2,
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

        const val A = "eu.kanade.tachiyomi.extension.en.a"
        const val B = "eu.kanade.tachiyomi.extension.en.b"
        const val C = "eu.kanade.tachiyomi.extension.en.c"
        const val LN_PLUGIN = "plugin"
    }
}
