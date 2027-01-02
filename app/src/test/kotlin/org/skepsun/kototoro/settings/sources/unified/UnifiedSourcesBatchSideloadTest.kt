package org.skepsun.kototoro.settings.sources.unified

import android.content.Context
import android.content.Intent
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import java.util.Collections
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.db.MangaDatabase
import org.skepsun.kototoro.core.edition.EditionProfile
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.explore.data.SourceDiscovery
import org.skepsun.kototoro.extensions.install.ExtensionInstallMode
import org.skepsun.kototoro.extensions.install.ExtensionInstallResult
import org.skepsun.kototoro.extensions.install.ExtensionInstallService
import org.skepsun.kototoro.extensions.install.SystemPackageInstallSession
import org.skepsun.kototoro.extensions.repo.ExternalExtensionRepoRepository
import org.skepsun.kototoro.extensions.repo.ExternalExtensionType
import org.skepsun.kototoro.extensions.repo.InstalledExtensionSignatureValidator
import org.skepsun.kototoro.extensions.repo.RepoAvailableExtension

/**
 * Drives the unified sources page's real "update all" path: [UnifiedSourcesViewModel] merges the installed
 * catalog with the repository indexes (the real merge decides which rows are updates), reads the #1199 setting
 * and hands every update to [ExtensionInstallService.install] in turn. The batch mixes system-installed APK
 * extensions of all four sideload ecosystems with an already managed copy and non-APK plugins, so the test
 * pins exactly which packages switch to the in-app sideload.
 *
 * Pure runs the same batch but only offers Mihon and JAR packages, so the other ecosystems must stay out of it.
 */
class UnifiedSourcesBatchSideloadTest {

    private lateinit var main: ExecutorCoroutineDispatcher
    private val collectors = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var viewModel: UnifiedSourcesViewModel? = null
    private val events = Collections.synchronizedList(mutableListOf<UnifiedSourcesEvent>())

    private val installCalls = Collections.synchronizedList(mutableListOf<Pair<String, ExtensionInstallMode>>())
    private val systemSession = mockk<SystemPackageInstallSession> {
        coEvery { awaitUserAction() } returns mockk<Intent>()
        coEvery { awaitCompletion() } just runs
    }
    private val installService = mockk<ExtensionInstallService>(relaxed = true) {
        every { downloadStates } returns MutableStateFlow(emptyMap())
        every { installing } returns MutableStateFlow(emptySet())
        coEvery { install(any(), any()) } answers {
            val mode = secondArg<ExtensionInstallMode>()
            installCalls += firstArg<RepoAvailableExtension>().pkgName to mode
            if (mode == ExtensionInstallMode.SYSTEM) {
                ExtensionInstallResult.RequiresInstaller(systemSession)
            } else {
                ExtensionInstallResult.Completed
            }
        }
    }

    @BeforeEach
    fun setUp() {
        main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(main)
    }

    @AfterEach
    fun tearDown() {
        // Wait for every ViewModel and collector coroutine to finish before Main is reset, otherwise a
        // late completion dispatches to the reset Main and leaks into the next test class.
        runBlocking {
            withTimeout(WAIT_MS) {
                viewModel?.viewModelScope?.coroutineContext?.get(Job)?.cancelAndJoin()
                collectors.coroutineContext[Job]?.cancelAndJoin()
            }
        }
        Dispatchers.resetMain()
        main.close()
    }

    @Test
    fun `enabled setting sideloads every system-installed APK update of a mixed batch without installer prompts`() {
        val vm = startViewModel(sideloadSystemApkUpdates = true)

        runBatch(vm)

        assertEquals(
            offeredUpdates(
                MIHON_SYSTEM to ExtensionInstallMode.LOCAL_APK,
                ANIYOMI_SYSTEM to ExtensionInstallMode.LOCAL_APK,
                IREADER_REPO to ExtensionInstallMode.LOCAL_APK,
                TSUNDOKU_SYSTEM to ExtensionInstallMode.LOCAL_APK,
                MIHON_MANAGED to ExtensionInstallMode.LOCAL_APK,
                CLOUDSTREAM_PLUGIN to ExtensionInstallMode.LOCAL_APK,
                JAR_PLUGIN to ExtensionInstallMode.LOCAL_APK,
            ),
            installCalls.toMap(),
        )
        coVerify(exactly = 0) { systemSession.awaitUserAction() }
        assertTrue(events.none { it is UnifiedSourcesEvent.StartInstall }, "no installer prompt expected: $events")
    }

    @Test
    fun `disabled setting keeps the system installer for system-installed packages of the same batch`() {
        val vm = startViewModel(sideloadSystemApkUpdates = false)

        runBatch(vm)

        assertEquals(
            offeredUpdates(
                MIHON_SYSTEM to ExtensionInstallMode.SYSTEM,
                ANIYOMI_SYSTEM to ExtensionInstallMode.SYSTEM,
                IREADER_REPO to ExtensionInstallMode.SYSTEM,
                TSUNDOKU_SYSTEM to ExtensionInstallMode.SYSTEM,
                MIHON_MANAGED to ExtensionInstallMode.LOCAL_APK,
                CLOUDSTREAM_PLUGIN to ExtensionInstallMode.LOCAL_APK,
                JAR_PLUGIN to ExtensionInstallMode.LOCAL_APK,
            ),
            installCalls.toMap(),
        )
        coVerify(exactly = if (EditionProfile.isPure) 1 else 4) { systemSession.awaitUserAction() }
    }

    @Test
    fun `single package update follows the setting`() {
        val updated = if (EditionProfile.isPure) MIHON_SYSTEM else ANIYOMI_SYSTEM
        val vm = startViewModel(sideloadSystemApkUpdates = true)
        awaitUntil("catalog") { updatePackages(vm).size == UPDATES }

        vm.installPackage(updatePackages(vm).single { it.packageName == updated }.id)
        awaitUntil("install") { installCalls.size == 1 }

        assertEquals(listOf(updated to ExtensionInstallMode.LOCAL_APK), installCalls.toList())
        coVerify(exactly = 0) { systemSession.awaitUserAction() }
    }

    // ---- harness ---------------------------------------------------------------------------

    /** The part of the full batch this edition offers. */
    private fun offeredUpdates(
        vararg modes: Pair<String, ExtensionInstallMode>,
    ): Map<String, ExtensionInstallMode> =
        if (EditionProfile.isPure) modes.toMap().filterKeys { it in PURE_UPDATES } else modes.toMap()

    private fun runBatch(vm: UnifiedSourcesViewModel) {
        awaitUntil("catalog") { updatePackages(vm).size == UPDATES }
        vm.onUpdateAllPackagesAction()
        awaitUntil("batch end") { installCalls.size == UPDATES && !vm.updateAllInProgress.value }
        assertTrue(installCalls.none { it.first == MIHON_CURRENT || it.first == MIHON_NEW }, "$installCalls")
        assertEquals(UPDATES, installCalls.map { it.first }.distinct().size, "each update installed once")
    }

    private fun updatePackages(vm: UnifiedSourcesViewModel): List<UnifiedSourcePackageItem> =
        (vm.uiState.value as? UnifiedSourcesUiState.Ready)
            ?.allPackages
            .orEmpty()
            .filter { it.state == UnifiedSourcePackageState.UPDATE_AVAILABLE }

    private fun startViewModel(sideloadSystemApkUpdates: Boolean): UnifiedSourcesViewModel {
        val context = mockk<Context>(relaxed = true) {
            every { getString(any()) } returns "message"
            every { getString(any(), *anyVararg()) } returns "message"
        }
        val settings = mockk<AppSettings>(relaxed = true) {
            every { observeChanges() } returns emptyFlow()
            every { extensionLanguages } returns setOf("en")
            every { isStrictExtensionLanguageFilter } returns false
            every { lnReaderRepoUrls } returns emptySet()
            every { legadoRepoUrls } returns emptySet()
            every { tvBoxRepoUrls } returns emptySet()
            every { isSideloadSystemApkUpdatesEnabled } returns sideloadSystemApkUpdates
        }
        val available = listOf(
            repoEntry(ExternalExtensionType.MIHON, MIHON_SYSTEM, 2),
            repoEntry(ExternalExtensionType.MIHON, MIHON_MANAGED, 2),
            repoEntry(ExternalExtensionType.MIHON, MIHON_CURRENT, 2),
            repoEntry(ExternalExtensionType.MIHON, MIHON_NEW, 1),
            repoEntry(ExternalExtensionType.ANIYOMI, ANIYOMI_SYSTEM, 2),
            repoEntry(ExternalExtensionType.IREADER, IREADER_REPO, 2),
            repoEntry(ExternalExtensionType.TSUNDOKU, TSUNDOKU_SYSTEM, 2),
            repoEntry(ExternalExtensionType.CLOUDSTREAM, CLOUDSTREAM_PLUGIN, 2),
            repoEntry(ExternalExtensionType.JAR, JAR_PLUGIN, 2),
        )
        val repoRepository = mockk<ExternalExtensionRepoRepository>(relaxed = true) {
            ExternalExtensionType.entries.forEach { type ->
                coEvery { getCatalogExtensions(type) } returns available.filter { it.type == type }
            }
        }
        val catalogRepository = mockk<UnifiedSourceCatalogRepository>(relaxed = true) {
            every { observeState() } returns flowOf(
                UnifiedSourceCatalogState(
                    packages = listOf(
                        installed(UnifiedSourceKind.MIHON, MIHON_SYSTEM, 1, SYSTEM),
                        installed(UnifiedSourceKind.MIHON, MIHON_MANAGED, 1, MANAGED),
                        installed(UnifiedSourceKind.MIHON, MIHON_CURRENT, 2, SYSTEM),
                        installed(UnifiedSourceKind.ANIYOMI, ANIYOMI_SYSTEM, 1, SYSTEM),
                        installed(UnifiedSourceKind.IREADER, IREADER_INSTALLED, 1, SYSTEM),
                        installed(UnifiedSourceKind.TSUNDOKU, TSUNDOKU_SYSTEM, 1, SYSTEM),
                        installed(UnifiedSourceKind.CLOUDSTREAM, CLOUDSTREAM_PLUGIN, 1, null),
                        installed(UnifiedSourceKind.JAR, JAR_PLUGIN, 1, null),
                    ),
                ),
            )
        }
        val database = mockk<MangaDatabase>(relaxed = true) {
            every { getSourceOriginsDao().observeAll() } returns flowOf(emptyList())
            every { getMangaDao().observeExtensionSourcesReferencedByUserState() } returns flowOf(emptyList())
        }
        val validator = mockk<InstalledExtensionSignatureValidator>(relaxed = true) {
            every { isTrusted(any(), any()) } returns true
        }
        val vm = UnifiedSourcesViewModel(
            appContext = context,
            catalogRepository = catalogRepository,
            contentSourcesRepository = mockk(relaxed = true) {
                // The page state is combined with this flow, and a relaxed mock's flow never emits.
                every { observeDiscovery() } returns flowOf(SourceDiscovery())
            },
            sourceAvailabilityRepository = mockk(relaxed = true),
            packageRemovalCleanup = mockk(relaxed = true),
            jsonSourceManager = mockk(relaxed = true),
            legadoHttpClient = mockk(relaxed = true),
            okHttpClient = mockk(relaxed = true),
            extensionRepoRepository = repoRepository,
            installService = installService,
            signatureValidator = validator,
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
        viewModel = vm
        // The screen keeps the state hot and listens for installer hand-offs.
        collectors.launch { vm.uiState.collect {} }
        collectors.launch { vm.events.collect { events += it } }
        return vm
    }

    private fun installed(
        kind: UnifiedSourceKind,
        packageName: String,
        versionCode: Long,
        location: UnifiedSourcePackageInstallLocation?,
    ) = UnifiedSourcePackageItem(
        id = "package:${kind.name}:$packageName",
        kind = kind,
        name = packageName,
        packageName = packageName,
        repositoryId = null,
        repositoryName = null,
        versionName = "1.$versionCode",
        versionCode = versionCode,
        language = "en",
        isInstalled = true,
        isNsfw = false,
        sourceCount = 1,
        sourceNames = listOf(packageName),
        installedVersionName = "1.$versionCode",
        installLocation = location,
    )

    private fun repoEntry(type: ExternalExtensionType, packageName: String, versionCode: Long) = RepoAvailableExtension(
        type = type,
        name = packageName,
        pkgName = packageName,
        versionName = "1.$versionCode",
        versionCode = versionCode,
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

    private fun awaitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + WAIT_MS
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) {
                throw AssertionError(
                    "timed out waiting for $what; installs=$installCalls state=${viewModel?.uiState?.value}",
                )
            }
            Thread.sleep(10)
        }
    }

    private companion object {
        const val WAIT_MS = 15_000L
        val SYSTEM = UnifiedSourcePackageInstallLocation.SYSTEM
        val MANAGED = UnifiedSourcePackageInstallLocation.LOCAL_APK

        const val MIHON_SYSTEM = "eu.kanade.tachiyomi.extension.en.systemonly"
        const val MIHON_MANAGED = "eu.kanade.tachiyomi.extension.en.managedonly"
        const val MIHON_CURRENT = "eu.kanade.tachiyomi.extension.en.current"
        const val MIHON_NEW = "eu.kanade.tachiyomi.extension.en.fresh"
        const val ANIYOMI_SYSTEM = "eu.kanade.tachiyomi.animeextension.en.systemonly"
        const val IREADER_REPO = "ireader-en-systemonly"
        const val IREADER_INSTALLED = "ireader.systemonly.en"
        const val TSUNDOKU_SYSTEM = "eu.kanade.tachiyomi.novelextension.en.systemonly"
        const val CLOUDSTREAM_PLUGIN = "com.example.cloudstream.plugin"
        const val JAR_PLUGIN = "example-parsers"

        val PURE_UPDATES = setOf(MIHON_SYSTEM, MIHON_MANAGED, JAR_PLUGIN)
        val UPDATES = if (EditionProfile.isPure) PURE_UPDATES.size else 7
    }
}
