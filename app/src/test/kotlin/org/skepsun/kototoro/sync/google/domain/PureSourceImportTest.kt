package org.skepsun.kototoro.sync.google.domain

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.core.extensions.GlobalExtensionManager
import org.skepsun.kototoro.extensions.repo.ExternalExtensionType
import org.skepsun.kototoro.sync.google.data.model.GoogleDriveSyncSnapshot
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionPackage
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionRepo
import java.io.File

class PureSourceImportTest {

    @TempDir
    lateinit var directory: File

    private val removals = HashMap<String, Any>()
    private val jarPrefs = mockk<SharedPreferences>(relaxed = true) { every { getLong(any(), any()) } returns -1L }
    private val removalPrefs = mockk<SharedPreferences> { every { all } answers { removals } }
    private val context = mockk<Context> {
        every { filesDir } answers { directory.resolve("files").apply { mkdirs() } }
        every { noBackupFilesDir } answers { directory.resolve("no_backup").apply { mkdirs() } }
        every { getSharedPreferences("jar_plugin_versions", any()) } returns jarPrefs
        every { getSharedPreferences("sync_extension_removals", any()) } returns removalPrefs
    }
    private val repository = GoogleDriveSyncRepository(
        context = context, settings = mockk(), appSettings = mockk(), auth = mockk(), api = mockk(), database = mockk(),
        favouritesRepository = mockk(), historyRepository = mockk(), trackingRepository = mockk(),
        mihonExtensionManager = mockk(), aniyomiExtensionManager = mockk(), ireaderExtensionManager = mockk(),
        tsundokuExtensionManager = mockk(), cloudstreamRuntimeManager = mockk(), settingsStore = mockk(),
        sourceStateModifiedStore = mockk(), pureCategoryReconciler = mockk(),
    )
    private val jar get() = File(context.filesDir, "plugins/parsers.jar")

    @BeforeEach
    fun setUp() {
        mockkObject(GlobalExtensionManager)
        every { GlobalExtensionManager.initialize(context) } returns Unit
    }

    @AfterEach
    fun tearDown() = unmockkObject(GlobalExtensionManager)

    @Test
    fun `only missing manga repositories are taken over`() {
        val local = repo(ExternalExtensionType.MIHON, "https://have.example", "have").toEntity().copy(name = "Renamed")
        val cloud = GoogleDriveSyncSnapshot(
            repositories = listOf(
                repo(ExternalExtensionType.MIHON, "https://have.example", "have"),
                repo(ExternalExtensionType.MIHON, "https://moved.example", "have"),
                repo(ExternalExtensionType.MIHON, "https://gone.example", "gone"),
                repo(ExternalExtensionType.ANIYOMI, "https://anime.example", "anime"),
                repo(ExternalExtensionType.MIHON, "https://new.example", "new"),
                repo(ExternalExtensionType.JAR, "https://jar.example", "jar"),
            ),
        )
        val imported = PureSourceImport.repositories(
            cloud, listOf(local), setOf(ExternalExtensionType.MIHON to "https://gone.example"),
        )
        assertEquals(listOf("https://new.example", "https://jar.example"), imported.map { it.baseUrl })
        assertTrue(imported.all { it.createdAt == 0L })
    }

    @Test
    fun `other ecosystems, removals of the full app and installed packages are left out`() {
        val cloud = GoogleDriveSyncSnapshot(
            extensions = listOf("mihon", "aniyomi", "ireader", "tsundoku", "cloudstream", "jar").map { ext(it, it) } +
                ext("mihon", "installed") + SyncExtensionPackage.tombstone("mihon", "deleted", 5),
        )
        val imported = PureSourceImport.extensions(cloud, emptySet()) { it.packageId == "installed" }
        assertEquals(listOf("mihon", "jar"), imported.map { it.packageId })
    }

    @Test
    fun `an extension is installed once and does not return after it was uninstalled`() = runTest {
        val cloud = GoogleDriveSyncSnapshot(extensions = listOf(ext("jar", "parsers")))
        assertTrue(repository.importFullAppExtensions(cloud).isEmpty())
        assertTrue(jar.isFile)

        assertTrue(jar.delete())
        repository.importFullAppExtensions(cloud)
        assertFalse(jar.exists())
    }

    @Test
    fun `a removal in the full app and a newer version there leave the installed file alone`() = runTest {
        repository.importFullAppExtensions(GoogleDriveSyncSnapshot(extensions = listOf(ext("jar", "parsers"))))
        repository.importFullAppExtensions(
            GoogleDriveSyncSnapshot(extensions = listOf(SyncExtensionPackage.tombstone("jar", "parsers", Long.MAX_VALUE))),
        )
        repository.importFullAppExtensions(GoogleDriveSyncSnapshot(extensions = listOf(ext("jar", "parsers.v9", "Yg=="))))
        assertEquals("a", jar.readText())
        assertEquals(1, jar.parentFile!!.list()!!.size)
    }

    @Test
    fun `an extension removed before the first sync is not installed under a versioned name`() = runTest {
        removals["jar/parsers"] = 7L
        repository.importFullAppExtensions(GoogleDriveSyncSnapshot(extensions = listOf(ext("jar", "parsers.v9"))))
        assertFalse(File(context.filesDir, "plugins/parsers.v9.jar").exists())
    }

    @Test
    fun `an extension that could not be installed is tried again`() = runTest {
        val broken = GoogleDriveSyncSnapshot(
            extensions = listOf(SyncExtensionPackage(packageId = "parsers", name = "Parsers", kind = "jar")),
        )
        assertEquals(listOf("Parsers"), repository.importFullAppExtensions(broken))
        repository.importFullAppExtensions(GoogleDriveSyncSnapshot(extensions = listOf(ext("jar", "parsers"))))
        assertTrue(jar.isFile)
    }

    private fun ext(kind: String, id: String, payload: String = "YQ==") = SyncExtensionPackage(
        packageId = id, name = id, kind = kind, fileName = "$id.jar", versionCode = 1, sizeBytes = 1,
        payloadBase64 = payload, isPayloadIncluded = true,
    )

    private fun repo(type: ExternalExtensionType, url: String, fingerprint: String) = SyncExtensionRepo(
        type = type, baseUrl = url, name = url, signingKeyFingerprint = fingerprint, createdAt = 10, updatedAt = 20,
    )
}
