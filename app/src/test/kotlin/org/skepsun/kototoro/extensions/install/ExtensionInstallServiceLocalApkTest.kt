package org.skepsun.kototoro.extensions.install

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.verify
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.core.db.dao.SourceOriginsDao
import org.skepsun.kototoro.core.db.entity.SourceOriginEntity
import org.skepsun.kototoro.core.github.GitHubMirrorCatalogRepository
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.prefs.GitHubMirrorCatalog
import org.skepsun.kototoro.extensions.repo.ExternalExtensionType
import org.skepsun.kototoro.extensions.repo.InstalledExtensionSignatureValidator
import org.skepsun.kototoro.extensions.repo.RepoAvailableExtension
import org.skepsun.kototoro.extensions.runtime.LocalApkExtensionSupport

/**
 * Drives [ExtensionInstallService.install] through its real LOCAL_APK path (download from a mock
 * server, archive parse, identity validation, managed store, origin record). This is the path the
 * #1199 opt-in setting routes system-installed APK updates through, so a rejected download must
 * leave the system copy, the previous managed copy and the recorded origin exactly as they were.
 */
class ExtensionInstallServiceLocalApkTest {

    @TempDir
    lateinit var root: File

    private lateinit var server: MockWebServer
    private lateinit var filesDir: File
    private lateinit var cacheDir: File
    private lateinit var codeCacheDir: File
    private val packageManager = mockk<PackageManager>()
    private val signatureValidator = mockk<InstalledExtensionSignatureValidator>(relaxed = true)
    private val sourceOriginsDao = mockk<SourceOriginsDao>(relaxed = true)
    private val systemPackageInstaller = mockk<SystemPackageInstaller>()

    private val systemCert = byteArrayOf(1, 2, 3, 4)
    private val foreignCert = byteArrayOf(9, 9, 9, 9)

    @BeforeEach
    fun setUp() {
        server = MockWebServer().apply { start() }
        filesDir = File(root, "files").apply { mkdirs() }
        cacheDir = File(root, "cache").apply { mkdirs() }
        codeCacheDir = File(root, "code_cache").apply { mkdirs() }
        mockkObject(LocalApkExtensionSupport)
    }

    @AfterEach
    fun tearDown() {
        unmockkObject(LocalApkExtensionSupport)
        server.shutdown()
    }

    @Test
    fun `update signed by a different certificate than the system copy is rejected without side effects`() = runTest {
        val extension = mihonExtension(versionCode = 5)
        val oldManaged = givenManagedCopy("mihon", extension.pkgName, "old managed v4")
        givenSystemCopySignedBy(extension.pkgName, systemCert)
        givenDownloadedArchive(extension.pkgName, versionCode = 5, cert = foreignCert)

        val error = runCatching { service().install(extension, ExtensionInstallMode.LOCAL_APK) }.exceptionOrNull()

        assertTrue(error is IllegalStateException, "expected a validation failure, got $error")
        assertNoManagedStoreOrOriginWrite()
        assertEquals("old managed v4", oldManaged.readText())
        assertDownloadDiscarded()
        verify(exactly = 0) { systemPackageInstaller.createSession(any(), any(), any()) }
    }

    @Test
    fun `update whose certificate does not match the repository signature hash is rejected`() = runTest {
        val extension = mihonExtension(versionCode = 5, signatureHash = sha256(systemCert))
        val oldManaged = givenManagedCopy("mihon", extension.pkgName, "old managed v4")
        givenSystemCopySignedBy(extension.pkgName, foreignCert)
        givenDownloadedArchive(extension.pkgName, versionCode = 5, cert = foreignCert)

        val error = runCatching { service().install(extension, ExtensionInstallMode.LOCAL_APK) }.exceptionOrNull()

        assertTrue(error is IllegalStateException, "expected a validation failure, got $error")
        assertNoManagedStoreOrOriginWrite()
        assertEquals("old managed v4", oldManaged.readText())
        assertDownloadDiscarded()
    }

    @Test
    fun `update with a different package name than the repository entry is rejected`() = runTest {
        val extension = mihonExtension(versionCode = 5)
        givenSystemCopySignedBy(extension.pkgName, systemCert)
        givenDownloadedArchive("eu.kanade.tachiyomi.extension.en.impostor", versionCode = 5, cert = systemCert)

        val error = runCatching { service().install(extension, ExtensionInstallMode.LOCAL_APK) }.exceptionOrNull()

        assertTrue(error is IllegalStateException, "expected a validation failure, got $error")
        assertNoManagedStoreOrOriginWrite()
        assertFalse(managedFile("mihon", extension.pkgName).exists())
        assertDownloadDiscarded()
    }

    @Test
    fun `system copy whose signature cannot be read fails closed`() = runTest {
        val extension = mihonExtension(versionCode = 5)
        every { signatureValidator.getInstalledSigningFingerprints(extension.pkgName) } returns emptySet()
        givenDownloadedArchive(extension.pkgName, versionCode = 5, cert = systemCert)

        val error = runCatching { service().install(extension, ExtensionInstallMode.LOCAL_APK) }.exceptionOrNull()

        assertTrue(error is IllegalStateException, "expected a validation failure, got $error")
        assertNoManagedStoreOrOriginWrite()
        assertDownloadDiscarded()
    }

    @Test
    fun `matching update is stored as the managed copy before the origin is recorded`() = runTest {
        val extension = mihonExtension(versionCode = 5, signatureHash = sha256(systemCert))
        val oldManaged = givenManagedCopy("mihon", extension.pkgName, "old managed v4")
        givenSystemCopySignedBy(extension.pkgName, systemCert)
        givenDownloadedArchive(extension.pkgName, versionCode = 5, cert = systemCert, body = "new archive v5")
        val origin = slot<SourceOriginEntity>()

        val result = service().install(extension, ExtensionInstallMode.LOCAL_APK)

        assertEquals(ExtensionInstallResult.Completed, result)
        assertEquals("new archive v5", oldManaged.readText())
        coVerify(exactly = 1) { sourceOriginsDao.upsert(capture(origin)) }
        assertEquals(5L, origin.captured.versionCode)
        assertEquals(extension.pkgName, origin.captured.packageName)
        io.mockk.coVerifyOrder {
            LocalApkExtensionSupport.storeManagedApk(any(), "mihon", extension.pkgName, any())
            sourceOriginsDao.upsert(any())
        }
        verify { signatureValidator.invalidate(extension.pkgName) }
        verify(exactly = 0) { systemPackageInstaller.createSession(any(), any(), any()) }
        assertDownloadDiscarded()
    }

    @Test
    fun `ireader update validates against the installed ireader package name`() = runTest {
        val extension = mihonExtension(versionCode = 3).copy(
            type = ExternalExtensionType.IREADER,
            pkgName = "ireader-en-demo",
        )
        val installedName = "ireader.demo.en"
        givenSystemCopySignedBy(installedName, systemCert)
        givenDownloadedArchive(installedName, versionCode = 3, cert = foreignCert)

        val error = runCatching { service().install(extension, ExtensionInstallMode.LOCAL_APK) }.exceptionOrNull()

        assertTrue(error is IllegalStateException, "expected a validation failure, got $error")
        verify { signatureValidator.getInstalledSigningFingerprints(installedName) }
        assertNoManagedStoreOrOriginWrite()
    }

    @Test
    fun `system install mode keeps the system installer and never writes a managed copy`() = runTest {
        val extension = mihonExtension(versionCode = 5)
        givenSystemCopySignedBy(extension.pkgName, systemCert)
        server.enqueue(MockResponse().setBody(Buffer().writeUtf8("system apk")))
        val session = mockk<SystemPackageInstallSession>()
        every { systemPackageInstaller.createSession(any(), extension.pkgName, 5L) } returns session

        val result = service().install(extension, ExtensionInstallMode.SYSTEM)

        assertTrue(result is ExtensionInstallResult.RequiresInstaller)
        verify(exactly = 0) { LocalApkExtensionSupport.storeManagedApk(any(), any(), any(), any()) }
        verify(exactly = 0) { packageManager.getPackageArchiveInfo(any<String>(), any<Int>()) }
    }

    @Test
    fun `retry keeps its archive when it replaces the session of the first attempt`() = runTest {
        SystemInstallerFixture().use { system ->
            val extension = mihonExtension(versionCode = 5)
            val service = service(system.installer)
            server.enqueue(MockResponse().setBody("first download"))
            server.enqueue(MockResponse().setBody("second download"))
            val first = service.installWithSystem(extension)
            first.awaitUserAction()

            val second = service.installWithSystem(extension)
            assertNotNull(second.awaitUserAction())

            assertTrue(first.isClosed())
            val archive = downloads().single()
            assertEquals("second download", archive.readText())
            assertEquals("apk", archive.extension)

            system.reportInstalled(extension.pkgName, version = 5)
            second.awaitCompletion()
            assertDownloadDiscarded()
        }
    }

    @Test
    fun `download that breaks off leaves no archive behind`() = runTest {
        server.enqueue(
            MockResponse().setBody("x".repeat(100_000)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
        )

        val result = runCatching { service().install(mihonExtension(versionCode = 5), ExtensionInstallMode.SYSTEM) }

        assertTrue(result.exceptionOrNull() is IOException, "$result")
        assertDownloadDiscarded()
    }

    @Test
    fun `cancelled download leaves no archive behind`(): Unit = runBlocking {
        val extension = mihonExtension(versionCode = 5)
        val service = service()
        server.enqueue(MockResponse().setBody("x".repeat(100_000)).throttleBody(1_000, 1, TimeUnit.SECONDS))
        val result = async(Dispatchers.IO) {
            runCatching { service.install(extension, ExtensionInstallMode.SYSTEM) }
        }
        withTimeout(10_000) { service.downloadStates.first { it[extension.pkgName]?.bytesRead ?: 0L > 0L } }

        service.cancelDownload(extension.pkgName)

        assertTrue(result.await().exceptionOrNull() is CancellationException)
        assertDownloadDiscarded()
    }

    @Test
    fun `archives of a killed process are removed later and recent ones kept`() = runTest {
        val directory = File(cacheDir, "extension-installs").apply { mkdirs() }
        val now = System.currentTimeMillis()
        File(directory, "stale.apk").apply { writeText("") }.setLastModified(now - 25 * 60 * 60_000L)
        val recent = File(directory, "recent.apk").apply { writeText("") }
        recent.setLastModified(now - 60 * 60_000L)
        server.enqueue(MockResponse().setResponseCode(404))

        runCatching { service().install(mihonExtension(versionCode = 5), ExtensionInstallMode.SYSTEM) }

        assertEquals(listOf(recent), downloads())
    }

    // ---- fixtures ------------------------------------------------------------------------

    private suspend fun ExtensionInstallService.installWithSystem(extension: RepoAvailableExtension) =
        (install(extension, ExtensionInstallMode.SYSTEM) as ExtensionInstallResult.RequiresInstaller).session

    private fun service(
        systemPackageInstaller: SystemPackageInstaller = this.systemPackageInstaller,
    ): ExtensionInstallService {
        val context = mockk<Context>(relaxed = true) {
            every { this@mockk.cacheDir } returns this@ExtensionInstallServiceLocalApkTest.cacheDir
            every { this@mockk.filesDir } returns this@ExtensionInstallServiceLocalApkTest.filesDir
            every { this@mockk.codeCacheDir } returns this@ExtensionInstallServiceLocalApkTest.codeCacheDir
            every { this@mockk.packageManager } returns this@ExtensionInstallServiceLocalApkTest.packageManager
        }
        val settings = mockk<AppSettings> { every { gitHubMirrorId } returns GitHubMirrorCatalog.NATIVE.id }
        val mirrors = mockk<GitHubMirrorCatalogRepository> {
            every { entry(any()) } returns GitHubMirrorCatalog.NATIVE
            every { entries } returns MutableStateFlow(listOf(GitHubMirrorCatalog.NATIVE))
        }
        return ExtensionInstallService(
            context = context,
            httpClient = OkHttpClient(),
            settings = settings,
            mirrorRepository = mirrors,
            cloudstreamRuntimeManager = mockk(),
            systemPackageInstaller = systemPackageInstaller,
            sourceOriginsDao = sourceOriginsDao,
            signatureValidator = signatureValidator,
        )
    }

    private fun mihonExtension(versionCode: Long, signatureHash: String = "") = RepoAvailableExtension(
        type = ExternalExtensionType.MIHON,
        name = "Demo",
        pkgName = "eu.kanade.tachiyomi.extension.en.demo",
        versionName = "1.4.$versionCode",
        versionCode = versionCode,
        libVersion = 1.4,
        lang = "en",
        isNsfw = false,
        sourceNames = listOf("Demo"),
        archiveName = "demo.apk",
        archiveUrl = server.url("/demo.apk").toString(),
        iconUrl = "",
        repoUrl = "https://example.test/repo",
        repoName = "Example",
        signatureHash = signatureHash,
        isCompatible = true,
    )

    private fun givenSystemCopySignedBy(installedName: String, cert: ByteArray) {
        every { signatureValidator.getInstalledSigningFingerprints(installedName) } returns setOf(sha256(cert))
    }

    private fun givenDownloadedArchive(
        packageName: String,
        versionCode: Int,
        cert: ByteArray,
        body: String = "downloaded archive",
    ) {
        server.enqueue(MockResponse().setBody(Buffer().writeUtf8(body)))
        every { packageManager.getPackageArchiveInfo(any<String>(), any<Int>()) } answers {
            PackageInfo().apply {
                this.packageName = packageName
                @Suppress("DEPRECATION")
                this.versionCode = versionCode
                applicationInfo = ApplicationInfo()
                @Suppress("DEPRECATION")
                signatures = arrayOf(signature(cert))
            }
        }
    }

    private fun givenManagedCopy(ecosystem: String, packageName: String, content: String): File {
        return managedFile(ecosystem, packageName).apply {
            parentFile!!.mkdirs()
            writeText(content)
        }
    }

    private fun managedFile(ecosystem: String, packageName: String): File =
        File(File(File(File(filesDir, "extensions"), ecosystem), packageName), "$packageName.apk")

    private fun assertNoManagedStoreOrOriginWrite() {
        verify(exactly = 0) { LocalApkExtensionSupport.storeManagedApk(any(), any(), any(), any()) }
        verify(exactly = 0) { LocalApkExtensionSupport.invalidateLoadCache(any(), any(), any()) }
        verify(exactly = 0) { signatureValidator.invalidate(any()) }
        coVerify(exactly = 0) { sourceOriginsDao.upsert(any()) }
    }

    private fun assertDownloadDiscarded() {
        val leftovers = downloads()
        assertTrue(leftovers.isEmpty(), "downloaded archive should be deleted, found $leftovers")
    }

    private fun downloads(): List<File> = File(cacheDir, "extension-installs").listFiles().orEmpty().toList()

    private fun signature(bytes: ByteArray): Signature = mockk {
        every { toByteArray() } returns bytes
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }
}
