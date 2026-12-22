package org.skepsun.kototoro.ireader

import android.content.Context
import android.content.pm.PackageManager
import io.mockk.every
import io.mockk.mockk
import ireader.core.kototorofixture.DedupFixtureIReaderSource
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.extensions.repo.ExternalExtensionType
import org.skepsun.kototoro.extensions.repo.RepoAvailableExtension
import org.skepsun.kototoro.extensions.runtime.LocalApkExtensionSupport
import org.skepsun.kototoro.ireader.model.IReaderExtensionInfo
import org.skepsun.kototoro.ireader.model.IReaderLoadResult
import org.skepsun.kototoro.settings.sources.extensions.ExtensionsBrowserEntryState
import org.skepsun.kototoro.settings.sources.extensions.ExtensionsBrowserListItem
import org.skepsun.kototoro.settings.sources.extensions.InstalledExtensionEntry
import org.skepsun.kototoro.settings.sources.extensions.buildExtensionsBrowserItems

/**
 * The real [IReaderExtensionLoader] over an IReader extension that exists both as a system install and as a
 * Kototoro-managed copy (the state an opt-in #1199 update leaves behind).
 *
 * - [IReaderExtensionLoader.getInstalledExtensions] merges both copies and extracts metadata without class
 *   loading, so its version and APK path say which copy won.
 * - [IReaderExtensionLoader.loadExtensions] / `loadExtension` stage the chosen APK into the code cache before
 *   instantiating the source. The fixture source class cannot exist on this Java 17 test JVM (see
 *   [DedupFixtureIReaderSource]), so these calls end in a real "Failed to load source" error, which the tests
 *   assert explicitly, and the staged bytes identify the copy that would have been instantiated.
 */
class IReaderExtensionLoaderManagedCopyTest {

    @TempDir
    lateinit var root: File

    private val pkg = DedupFixtureIReaderSource.PACKAGE_NAME

    @Test
    fun `newer managed copy wins the metadata scan and is the copy staged for loading`() {
        val device = Device(root).apply {
            installSystem(versionCode = 1)
            writeManagedArchive(versionCode = 2)
        }

        assertEquals(listOf(Picked(2, device.managedPath)), device.scan())
        assertEquals(device.managedBytes(), device.stagedByLoadAll())
        assertEquals(device.managedBytes(), device.stagedByLoadOne())
    }

    @Test
    fun `equal versions keep the system copy in the scan and for loading`() {
        val device = Device(root).apply {
            installSystem(versionCode = 2)
            writeManagedArchive(versionCode = 2)
        }

        assertEquals(listOf(Picked(2, device.systemPath)), device.scan())
        assertEquals(device.systemBytes(), device.stagedByLoadAll())
        assertEquals(device.systemBytes(), device.stagedByLoadOne())
    }

    @Test
    fun `newer system copy wins over a stale managed copy`() {
        val device = Device(root).apply {
            installSystem(versionCode = 3)
            writeManagedArchive(versionCode = 2)
        }

        assertEquals(listOf(Picked(3, device.systemPath)), device.scan())
        assertEquals(device.systemBytes(), device.stagedByLoadAll())
    }

    @Test
    fun `rescan with a fresh loader after a sideloaded update returns the new version once and clears the update`() {
        val device = Device(root).apply { installSystem(versionCode = 1) }
        val offered = repoEntry(versionCode = 2)

        val before = device.scan()
        assertEquals(listOf(Picked(1, device.systemPath)), before)
        assertEquals(ExtensionsBrowserEntryState.UPDATE_AVAILABLE, browserState(before.single(), offered))
        assertEquals(device.systemBytes(), device.stagedByLoadAll())

        // The store call ExtensionInstallService makes once the downloaded APK passed validation.
        device.storeManagedUpdate(versionCode = 2)

        val after = device.scan()
        assertEquals(listOf(Picked(2, device.managedPath)), after)
        assertEquals(ExtensionsBrowserEntryState.INSTALLED, browserState(after.single(), offered))
        assertEquals(after, device.scan(), "a further rescan must be stable")
        assertEquals(device.managedBytes(), device.stagedByLoadAll())
        assertTrue(File(device.systemPath).isFile, "the system copy is kept")
    }

    // ---- harness ---------------------------------------------------------------------------

    private data class Picked(val versionCode: Long, val apkPath: String)

    private inner class Device(root: File) {
        private val filesDir = File(root, "files").apply { mkdirs() }
        private val codeCacheDir = File(root, "code_cache").apply { mkdirs() }
        private val systemApk = File(root, "data/app/$pkg/base.apk")
        private val managedApk = File(
            File(File(File(filesDir, "extensions"), "ireader"), pkg),
            "$pkg.apk",
        )
        private var systemVersion: Int? = null
        private val archiveVersions = HashMap<String, Int>()
        private val packageManager = mockk<PackageManager>()
        private val context = mockk<Context>()

        val systemPath: String get() = systemApk.absolutePath
        val managedPath: String get() = managedApk.absolutePath

        init {
            every { context.packageManager } returns packageManager
            every { context.filesDir } returns filesDir
            every { context.codeCacheDir } returns codeCacheDir
            every { context.classLoader } returns IReaderExtensionLoaderManagedCopyTest::class.java.classLoader!!
            every { packageManager.getApplicationLabel(any()) } returns "IReader: Dedup"
            every { packageManager.getInstalledPackages(any<Int>()) } answers {
                listOfNotNull(systemVersion?.let { DedupFixtureIReaderSource.packageInfo(it, systemPath) })
            }
            every { packageManager.getPackageInfo(any<String>(), any<Int>()) } answers {
                val version = systemVersion
                if (firstArg<String>() != pkg || version == null) {
                    throw PackageManager.NameNotFoundException(firstArg())
                }
                DedupFixtureIReaderSource.packageInfo(version, systemPath)
            }
            every { packageManager.getPackageArchiveInfo(any<String>(), any<Int>()) } answers {
                archiveVersions[File(firstArg<String>()).absolutePath]
                    ?.let { DedupFixtureIReaderSource.packageInfo(it, sourceDir = null) }
            }
        }

        fun installSystem(versionCode: Int) {
            systemApk.parentFile!!.mkdirs()
            systemApk.writeText("system apk v$versionCode")
            systemVersion = versionCode
        }

        fun writeManagedArchive(versionCode: Int) {
            managedApk.parentFile!!.mkdirs()
            managedApk.writeText("managed archive v$versionCode")
            archiveVersions[managedApk.absolutePath] = versionCode
        }

        fun storeManagedUpdate(versionCode: Int) {
            val download = File(root, "download-$versionCode.apk")
            download.writeText("sideloaded archive v$versionCode")
            val stored = LocalApkExtensionSupport.storeManagedApk(context, "ireader", pkg, download)
            assertEquals(managedPath, stored.absolutePath)
            archiveVersions[stored.absolutePath] = versionCode
        }

        fun systemBytes(): String = systemApk.readText()

        fun managedBytes(): String = managedApk.readText()

        /** A fresh loader each time, as after a process restart. */
        private fun newLoader() = IReaderExtensionLoader(context, mockk(), mockk(), mockk())

        fun scan(): List<Picked> = newLoader().getInstalledExtensions(context).map(::picked)

        fun stagedByLoadAll(): String {
            val results = runBlocking { newLoader().loadExtensions(context) }
            assertEquals(1, results.size, "one candidate per package, got $results")
            assertStoppedAtSourceInstantiation(results.single())
            return stagedCopy()
        }

        fun stagedByLoadOne(): String {
            val result = runBlocking { newLoader().loadExtension(context, pkg) }
            assertStoppedAtSourceInstantiation(checkNotNull(result) { "the package must resolve" })
            return stagedCopy()
        }

        private fun picked(info: IReaderExtensionInfo): Picked {
            assertEquals(pkg, info.pkgName)
            assertEquals(DedupFixtureIReaderSource.SOURCE_CLASS, info.sourceClassName)
            return Picked(info.versionCode, info.apkPath)
        }

        /** The copy prepareLoadableApkPath hands to the extension class loader. */
        private fun stagedCopy(): String =
            File(File(codeCacheDir, "extension_apk_cache"), "ireader-$pkg.apk").readText()

        private fun assertStoppedAtSourceInstantiation(result: IReaderLoadResult) {
            check(result is IReaderLoadResult.Error) {
                "expected the absent fixture class to stop loading, got $result"
            }
            assertEquals(pkg, result.pkgName)
            assertTrue(result.message.startsWith("Failed to load source"), result.message)
            val cause = result.exception
            assertTrue(
                cause is ClassNotFoundException &&
                    cause.message.orEmpty().contains(DedupFixtureIReaderSource.SOURCE_CLASS),
                "loading must fail only on the absent source class, got $cause",
            )
        }
    }

    private fun browserState(picked: Picked, offered: RepoAvailableExtension): ExtensionsBrowserEntryState {
        val items = buildExtensionsBrowserItems(
            type = ExternalExtensionType.IREADER,
            installed = listOf(
                InstalledExtensionEntry(
                    pkgName = pkg,
                    name = "Dedup",
                    versionName = DedupFixtureIReaderSource.versionName(picked.versionCode.toInt()),
                    versionCode = picked.versionCode,
                    libVersion = 2.0,
                    lang = "en",
                    isNsfw = false,
                    sourceNames = listOf("Dedup"),
                ),
            ),
            available = listOf(offered),
            downloadStates = emptyMap(),
            selectedExtensionLanguages = setOf("en"),
            collapsedLanguageGroups = emptySet(),
            query = "",
            isTrustedPackage = { _, _ -> true },
        )
        return items.filterIsInstance<ExtensionsBrowserListItem.Entry>().single().state
    }

    private fun repoEntry(versionCode: Long) = RepoAvailableExtension(
        type = ExternalExtensionType.IREADER,
        name = "Dedup",
        pkgName = DedupFixtureIReaderSource.REPO_PACKAGE_NAME,
        versionName = DedupFixtureIReaderSource.versionName(versionCode.toInt()),
        versionCode = versionCode,
        libVersion = 2.0,
        lang = "en",
        isNsfw = false,
        sourceNames = listOf("Dedup"),
        archiveName = "${DedupFixtureIReaderSource.REPO_PACKAGE_NAME}.apk",
        archiveUrl = null,
        iconUrl = "",
        repoUrl = "https://example.test/repo",
        repoName = "Example",
        signatureHash = "",
        isCompatible = true,
    )
}
