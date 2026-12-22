package org.skepsun.kototoro.settings.sources.extensions

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.extensions.install.ExtensionInstallMode
import org.skepsun.kototoro.extensions.install.ExtensionInstallResult
import org.skepsun.kototoro.extensions.install.ExtensionInstallService
import org.skepsun.kototoro.extensions.install.SystemPackageInstallSession
import org.skepsun.kototoro.extensions.repo.ExternalExtensionRepoRepository
import org.skepsun.kototoro.extensions.repo.ExternalExtensionType
import org.skepsun.kototoro.extensions.repo.InstalledExtensionSignatureValidator
import org.skepsun.kototoro.extensions.repo.RepoAvailableExtension
import org.skepsun.kototoro.mihon.MihonExtensionManager
import org.skepsun.kototoro.mihon.model.MihonLoadResult

/**
 * Drives the per-ecosystem extensions page's real "update all" path: the [ExtensionsBrowserViewModel] reads the
 * #1199 setting, builds the update list from the installed and repository state, and hands every package to
 * [ExtensionInstallService.install] one after another. Only the service and the platform are faked, so the
 * asserted install modes and installer prompts are the ones a user would get.
 */
class ExtensionsBrowserBatchSideloadTest {

    private lateinit var main: ExecutorCoroutineDispatcher
    private val collectors = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var viewModel: ExtensionsBrowserViewModel? = null

    private val installCalls = Collections.synchronizedList(mutableListOf<Pair<String, ExtensionInstallMode>>())
    private val systemSession = mockk<SystemPackageInstallSession> {
        coEvery { awaitUserAction() } returns mockk<Intent>()
        coEvery { awaitCompletion() } just runs
    }
    private val installService = mockk<ExtensionInstallService> {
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
    private val mihonManager = mockk<MihonExtensionManager>(relaxed = true)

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
    fun `enabled setting updates a mixed batch entirely through the in-app sideload without installer prompts`() {
        val vm = startViewModel(sideloadSystemApkUpdates = true)

        runBatch(vm, expectedInstalls = 3)

        assertEquals(
            mapOf(
                SYSTEM_PKG to ExtensionInstallMode.LOCAL_APK,
                MANAGED_PKG to ExtensionInstallMode.LOCAL_APK,
                BOTH_PKG to ExtensionInstallMode.LOCAL_APK,
            ),
            installCalls.toMap(),
        )
        coVerify(exactly = 0) { systemSession.awaitUserAction() }
        assertNull(vm.onInstallIntent.value, "no system installer confirmation may be requested")
        // The batch defers reloads and reloads the ecosystem exactly once when it ends (#778).
        coVerify(timeout = WAIT_MS, exactly = 1) { mihonManager.loadExtensions() }
    }

    @Test
    fun `disabled setting keeps the system installer for system-installed packages in the same batch`() {
        val vm = startViewModel(sideloadSystemApkUpdates = false)

        runBatch(vm, expectedInstalls = 3)

        assertEquals(
            mapOf(
                SYSTEM_PKG to ExtensionInstallMode.SYSTEM,
                MANAGED_PKG to ExtensionInstallMode.LOCAL_APK,
                BOTH_PKG to ExtensionInstallMode.LOCAL_APK,
            ),
            installCalls.toMap(),
        )
        coVerify(exactly = 1) { systemSession.awaitUserAction() }
        assertTrue(vm.onInstallIntent.value != null, "the system copy still asks for the installer confirmation")
    }

    @Test
    fun `single update follows the setting and leaves new installs on their usual route`() {
        val vm = startViewModel(sideloadSystemApkUpdates = true)
        awaitUntil("update list") { vm.items.value.entries().count { it.state == UPDATE } == 3 }

        vm.install(vm.items.value.entries().single { it.pkgName == SYSTEM_PKG })
        vm.install(vm.items.value.entries().single { it.pkgName == NEW_PKG })
        awaitUntil("two installs") { installCalls.size == 2 }

        assertEquals(
            mapOf(SYSTEM_PKG to ExtensionInstallMode.LOCAL_APK, NEW_PKG to ExtensionInstallMode.LOCAL_APK),
            installCalls.toMap(),
        )
        coVerify(exactly = 0) { systemSession.awaitUserAction() }
    }

    // ---- harness ---------------------------------------------------------------------------

    private fun runBatch(vm: ExtensionsBrowserViewModel, expectedInstalls: Int) {
        awaitUntil("update list") { vm.items.value.entries().count { it.state == UPDATE } == expectedInstalls }
        vm.onUpdateAllAction()
        awaitUntil("batch start") { vm.updateAllInProgress.value || installCalls.size == expectedInstalls }
        awaitUntil("batch end") { !vm.updateAllInProgress.value && installCalls.size == expectedInstalls }
        // Up-to-date and not-installed packages are never part of an update batch.
        assertTrue(installCalls.none { it.first == CURRENT_PKG || it.first == NEW_PKG }, "$installCalls")
    }

    private fun startViewModel(sideloadSystemApkUpdates: Boolean): ExtensionsBrowserViewModel {
        val packageManager = mockk<PackageManager> {
            every { getPackageInfo(any<String>(), any<Int>()) } answers {
                if (firstArg<String>() !in SYSTEM_INSTALLED) throw PackageManager.NameNotFoundException()
                PackageInfo()
            }
        }
        val context = mockk<Context>(relaxed = true) {
            every { this@mockk.packageManager } returns packageManager
            every { getString(any()) } returns "message"
            every { getString(any(), *anyVararg()) } returns "message"
        }
        val settings = mockk<AppSettings>(relaxed = true) {
            every { observeChanges() } returns emptyFlow()
            every { extensionLanguages } returns setOf("en")
            every { isStrictExtensionLanguageFilter } returns false
            every { isSideloadSystemApkUpdatesEnabled } returns sideloadSystemApkUpdates
        }
        val repoRepository = mockk<ExternalExtensionRepoRepository>(relaxed = true) {
            every { observeByType(any()) } returns flowOf(emptyList())
            coEvery { refresh(any<ExternalExtensionType>()) } just runs
            coEvery { getCatalogExtensions(ExternalExtensionType.MIHON) } returns listOf(
                repoEntry(SYSTEM_PKG, 2),
                repoEntry(MANAGED_PKG, 2),
                repoEntry(BOTH_PKG, 2),
                repoEntry(CURRENT_PKG, 2),
                repoEntry(NEW_PKG, 1),
            )
        }
        val validator = mockk<InstalledExtensionSignatureValidator> {
            every { isTrusted(any(), any()) } returns true
        }
        every { mihonManager.installedExtensions } returns MutableStateFlow(
            listOf(
                installed(SYSTEM_PKG, 1, managed = false),
                installed(MANAGED_PKG, 1, managed = true),
                installed(BOTH_PKG, 1, managed = true),
                installed(CURRENT_PKG, 2, managed = false),
            ),
        )
        val vm = ExtensionsBrowserViewModel(
            savedStateHandle = SavedStateHandle(mapOf(ARG_EXTENSION_TYPE to ExternalExtensionType.MIHON.name)),
            appContext = context,
            settings = settings,
            repoRepository = repoRepository,
            installService = installService,
            signatureValidator = validator,
            mihonExtensionManager = mihonManager,
            aniyomiExtensionManager = mockk(relaxed = true),
            ireaderExtensionManager = mockk(relaxed = true),
            cloudstreamRuntimeManager = mockk(relaxed = true),
            packageRemovalCleanup = mockk(relaxed = true),
            catalogRepository = mockk(relaxed = true),
            tsundokuExtensionManager = mockk(relaxed = true),
        )
        viewModel = vm
        // The page keeps these flows hot while it is shown.
        collectors.launch { vm.items.collect {} }
        collectors.launch { vm.updateCount.collect {} }
        return vm
    }

    private fun installed(packageName: String, versionCode: Long, managed: Boolean) = MihonLoadResult.Success(
        pkgName = packageName,
        appName = "Tachiyomi: $packageName",
        versionCode = versionCode,
        versionName = "1.4.$versionCode",
        libVersion = 1.4,
        lang = "en",
        isNsfw = false,
        sources = emptyList(),
        isManagedLocal = managed,
    )

    private fun repoEntry(packageName: String, versionCode: Long) = RepoAvailableExtension(
        type = ExternalExtensionType.MIHON,
        name = packageName.substringAfterLast('.'),
        pkgName = packageName,
        versionName = "1.4.$versionCode",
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

    private fun List<ExtensionsBrowserListItem>.entries() = filterIsInstance<ExtensionsBrowserListItem.Entry>()

    private fun awaitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + WAIT_MS
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) {
                throw AssertionError("timed out waiting for $what; installs=$installCalls")
            }
            Thread.sleep(10)
        }
    }

    private companion object {
        const val WAIT_MS = 10_000L
        val UPDATE = ExtensionsBrowserEntryState.UPDATE_AVAILABLE

        /** Installed by the system only: the case the opt-in setting switches. */
        const val SYSTEM_PKG = "eu.kanade.tachiyomi.extension.en.systemonly"

        /** Already a Kototoro-managed copy, no system install. */
        const val MANAGED_PKG = "eu.kanade.tachiyomi.extension.en.managedonly"

        /** An earlier opt-in update: the system copy is kept and the managed copy is the loaded one. */
        const val BOTH_PKG = "eu.kanade.tachiyomi.extension.en.both"

        /** Installed and up to date. */
        const val CURRENT_PKG = "eu.kanade.tachiyomi.extension.en.current"

        /** Offered by the repository but not installed. */
        const val NEW_PKG = "eu.kanade.tachiyomi.extension.en.fresh"

        val SYSTEM_INSTALLED = setOf(SYSTEM_PKG, BOTH_PKG, CURRENT_PKG)
    }
}
