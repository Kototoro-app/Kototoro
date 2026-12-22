package org.skepsun.kototoro.extensions.runtime

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.FeatureInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Bundle
import dagger.Lazy
import eu.kanade.tachiyomi.animesource.kototorofixture.DedupFixtureAnimeSource
import eu.kanade.tachiyomi.source.kototorofixture.DedupFixtureMangaSource
import eu.kanade.tachiyomi.source.kototorofixture.DedupFixtureNovelSource
import io.mockk.every
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.fail
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.aniyomi.AniyomiExtensionLoader
import org.skepsun.kototoro.aniyomi.compat.KotoAniyomiInjektBridge
import org.skepsun.kototoro.aniyomi.model.AniyomiLoadResult
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.extensions.repo.ExternalExtensionType
import org.skepsun.kototoro.extensions.repo.RepoAvailableExtension
import org.skepsun.kototoro.mihon.MihonExtensionLoader
import org.skepsun.kototoro.mihon.compat.KotoInjektBridge
import org.skepsun.kototoro.mihon.model.MihonLoadResult
import org.skepsun.kototoro.settings.sources.extensions.ExtensionsBrowserEntryState
import org.skepsun.kototoro.settings.sources.extensions.ExtensionsBrowserListItem
import org.skepsun.kototoro.settings.sources.extensions.InstalledExtensionEntry
import org.skepsun.kototoro.settings.sources.extensions.buildExtensionsBrowserItems
import org.skepsun.kototoro.tsundoku.TsundokuApkAccessors
import org.skepsun.kototoro.tsundoku.TsundokuExtensionLoader
import org.skepsun.kototoro.tsundoku.TsundokuLoadResult

/**
 * Runs the real Mihon, Aniyomi and Tsundoku APK extension loaders over a package that
 * exists both as a system install and as a Kototoro-managed sideloaded copy, as it does after the
 * #1199 opt-in update keeps the system copy. Scans go through the real managed-directory index and
 * the real success path (class loading resolves test fixtures through each loader's own parent
 * delegation), so the asserted version and managed flag are the ones the extension pages receive.
 *
 * IReader is not covered here: its source API ships Java 21 bytecode and the unit tests run on Java 17,
 * so neither its loader nor a fixture source can be loaded in this JVM.
 */
class ApkExtensionLoaderManagedCopyDedupTest {

    @TempDir
    lateinit var root: File

    // ---- newer managed copy wins ----------------------------------------------------------

    @Test
    fun `mihon prefers the newer managed copy over the system copy`() = newerManagedCopyWins(Ecosystem.MIHON)

    @Test
    fun `aniyomi prefers the newer managed copy over the system copy`() = newerManagedCopyWins(Ecosystem.ANIYOMI)


    @Test
    fun `tsundoku prefers the newer managed copy over the system copy`() = newerManagedCopyWins(Ecosystem.TSUNDOKU)

    // ---- equal versions keep the system copy ----------------------------------------------

    @Test
    fun `mihon keeps the system copy when versions are equal`() = equalVersionKeepsSystem(Ecosystem.MIHON)

    @Test
    fun `aniyomi keeps the system copy when versions are equal`() = equalVersionKeepsSystem(Ecosystem.ANIYOMI)


    @Test
    fun `tsundoku keeps the system copy when versions are equal`() = equalVersionKeepsSystem(Ecosystem.TSUNDOKU)

    // ---- a newer system copy still wins over a stale managed copy -------------------------

    @Test
    fun `mihon keeps a newer system copy over a stale managed copy`() = newerSystemCopyWins(Ecosystem.MIHON)

    @Test
    fun `aniyomi keeps a newer system copy over a stale managed copy`() = newerSystemCopyWins(Ecosystem.ANIYOMI)


    @Test
    fun `tsundoku keeps a newer system copy over a stale managed copy`() = newerSystemCopyWins(Ecosystem.TSUNDOKU)

    // ---- rescan after a sideloaded update (fresh loader, as after a restart) --------------

    @Test
    fun `mihon rescan after a sideloaded update loads the new version once and clears the update`() =
        rescanAfterSideloadedUpdate(Ecosystem.MIHON)

    @Test
    fun `aniyomi rescan after a sideloaded update loads the new version once and clears the update`() =
        rescanAfterSideloadedUpdate(Ecosystem.ANIYOMI)


    @Test
    fun `tsundoku rescan after a sideloaded update loads the new version once and clears the update`() =
        rescanAfterSideloadedUpdate(Ecosystem.TSUNDOKU)

    // ---- scenarios ------------------------------------------------------------------------

    private fun newerManagedCopyWins(ecosystem: Ecosystem) {
        val device = FakeDevice(root, ecosystem)
        device.installSystem(versionCode = 1)
        device.writeManagedArchive(versionCode = 2)

        val all = runBlocking { device.newLoader().loadAll() }
        val one = runBlocking { device.newLoader().loadOne(ecosystem.installedPackageName) }

        assertEquals(listOf(Loaded(ecosystem.installedPackageName, 2L, true)), all, "$ecosystem full scan")
        assertEquals(Loaded(ecosystem.installedPackageName, 2L, true), one, "$ecosystem single reload")
    }

    private fun equalVersionKeepsSystem(ecosystem: Ecosystem) {
        val device = FakeDevice(root, ecosystem)
        device.installSystem(versionCode = 2)
        device.writeManagedArchive(versionCode = 2)

        val all = runBlocking { device.newLoader().loadAll() }
        val one = runBlocking { device.newLoader().loadOne(ecosystem.installedPackageName) }

        assertEquals(listOf(Loaded(ecosystem.installedPackageName, 2L, false)), all, "$ecosystem full scan")
        assertEquals(Loaded(ecosystem.installedPackageName, 2L, false), one, "$ecosystem single reload")
    }

    private fun newerSystemCopyWins(ecosystem: Ecosystem) {
        val device = FakeDevice(root, ecosystem)
        device.installSystem(versionCode = 3)
        device.writeManagedArchive(versionCode = 2)

        val all = runBlocking { device.newLoader().loadAll() }

        assertEquals(listOf(Loaded(ecosystem.installedPackageName, 3L, false)), all, "$ecosystem full scan")
    }

    private fun rescanAfterSideloadedUpdate(ecosystem: Ecosystem) {
        val device = FakeDevice(root, ecosystem)
        device.installSystem(versionCode = 1)
        val offered = ecosystem.repoEntry(versionCode = 2)

        val before = runBlocking { device.newLoader().loadAll() }
        assertEquals(listOf(Loaded(ecosystem.installedPackageName, 1L, false)), before)
        assertEquals(ExtensionsBrowserEntryState.UPDATE_AVAILABLE, browserState(ecosystem, before.single(), offered))

        // The same store call ExtensionInstallService makes after the APK passed validation.
        device.storeManagedUpdate(versionCode = 2)

        val after = runBlocking { device.newLoader().loadAll() }
        assertEquals(listOf(Loaded(ecosystem.installedPackageName, 2L, true)), after, "$ecosystem rescan")
        assertTrue(device.systemPackageStillInstalled(), "system copy must be kept")
        assertEquals(ExtensionsBrowserEntryState.INSTALLED, browserState(ecosystem, after.single(), offered))
        val again = runBlocking { device.newLoader().loadAll() }
        assertEquals(after, again, "$ecosystem second rescan must be stable")
    }

    /** State of the repo entry on the per-ecosystem extensions page for the scanned package. */
    private fun browserState(
        ecosystem: Ecosystem,
        loaded: Loaded,
        offered: RepoAvailableExtension,
    ): ExtensionsBrowserEntryState {
        val items = buildExtensionsBrowserItems(
            type = ecosystem.type,
            installed = listOf(
                InstalledExtensionEntry(
                    pkgName = loaded.packageName,
                    name = "Dedup",
                    versionName = ecosystem.versionName(loaded.versionCode),
                    versionCode = loaded.versionCode,
                    libVersion = offered.libVersion,
                    lang = "en",
                    isNsfw = false,
                    sourceNames = listOf("Dedup"),
                    isManagedLocal = loaded.isManagedLocal,
                ),
            ),
            available = listOf(offered),
            downloadStates = emptyMap(),
            selectedExtensionLanguages = setOf("en"),
            collapsedLanguageGroups = emptySet(),
            query = "",
            isTrustedPackage = { _, _ -> true },
        )
        val entries = items.filterIsInstance<ExtensionsBrowserListItem.Entry>()
        assertEquals(1, entries.size, "one entry per package, got $entries")
        return entries.single().state
    }

    // ---- fixtures ------------------------------------------------------------------------

    private data class Loaded(val packageName: String, val versionCode: Long, val isManagedLocal: Boolean)

    private interface LoaderUnderTest {
        suspend fun loadAll(): List<Loaded>
        suspend fun loadOne(packageName: String): Loaded?
    }

    private enum class Ecosystem(
        val type: ExternalExtensionType,
        val dir: String,
        val installedPackageName: String,
        val repoPackageName: String,
        val feature: String,
        val sourceClassKey: String,
        val sourceClass: String,
        private val versionPrefix: String,
        val repoLibVersion: Double,
    ) {
        MIHON(
            type = ExternalExtensionType.MIHON,
            dir = "mihon",
            installedPackageName = "eu.kanade.tachiyomi.extension.en.dedup",
            repoPackageName = "eu.kanade.tachiyomi.extension.en.dedup",
            feature = "tachiyomi.extension",
            sourceClassKey = "tachiyomi.extension.class",
            sourceClass = DedupFixtureMangaSource::class.java.name,
            versionPrefix = "1.4.",
            repoLibVersion = 1.4,
        ),
        ANIYOMI(
            type = ExternalExtensionType.ANIYOMI,
            dir = "aniyomi",
            installedPackageName = "eu.kanade.tachiyomi.animeextension.en.dedup",
            repoPackageName = "eu.kanade.tachiyomi.animeextension.en.dedup",
            feature = "tachiyomi.animeextension",
            sourceClassKey = "tachiyomi.animeextension.class",
            sourceClass = DedupFixtureAnimeSource::class.java.name,
            versionPrefix = "14.",
            repoLibVersion = 14.0,
        ),
        TSUNDOKU(
            type = ExternalExtensionType.TSUNDOKU,
            dir = "tsundoku",
            installedPackageName = "eu.kanade.tachiyomi.novelextension.en.dedup",
            repoPackageName = "eu.kanade.tachiyomi.novelextension.en.dedup",
            feature = "tachiyomi.novelextension",
            sourceClassKey = "tachiyomi.novelextension.class",
            sourceClass = DedupFixtureNovelSource::class.java.name,
            versionPrefix = "1.4.",
            repoLibVersion = 1.4,
        ),
        ;

        fun versionName(versionCode: Long) = "$versionPrefix$versionCode"

        fun repoEntry(versionCode: Long) = RepoAvailableExtension(
            type = type,
            name = "Dedup",
            pkgName = repoPackageName,
            versionName = versionName(versionCode),
            versionCode = versionCode,
            libVersion = repoLibVersion,
            lang = "en",
            isNsfw = false,
            sourceNames = listOf("Dedup"),
            archiveName = "$repoPackageName.apk",
            archiveUrl = null,
            iconUrl = "",
            repoUrl = "https://example.test/repo",
            repoName = "Example",
            signatureHash = "",
            isCompatible = true,
        )
    }

    /** A device with a mocked PackageManager and real app-private directories. */
    private class FakeDevice(root: File, private val ecosystem: Ecosystem) {
        private val testClassLoader: ClassLoader = FakeDevice::class.java.classLoader!!
        private val filesDir = File(root, "files").apply { mkdirs() }
        private val codeCacheDir = File(root, "code_cache").apply { mkdirs() }
        private val downloads = File(root, "downloads").apply { mkdirs() }
        private var systemVersion: Int? = null
        private val archiveVersions = HashMap<String, Int>()
        private val packageManager = mockk<PackageManager>(relaxed = true)
        val context: Context = mockk(relaxed = true)

        init {
            every { context.packageManager } returns packageManager
            every { context.classLoader } returns testClassLoader
            every { context.applicationContext } returns context
            every { context.filesDir } returns filesDir
            every { context.codeCacheDir } returns codeCacheDir
            every { packageManager.getApplicationLabel(any()) } returns "Dedup"
            every { packageManager.getInstalledPackages(any<Int>()) } answers {
                listOfNotNull(
                    systemVersion?.let { packageInfo(it, "/data/app/${ecosystem.installedPackageName}/base.apk") },
                )
            }
            every { packageManager.getPackageInfo(any<String>(), any<Int>()) } answers {
                val version = systemVersion
                if (firstArg<String>() != ecosystem.installedPackageName || version == null) {
                    throw PackageManager.NameNotFoundException(firstArg())
                }
                packageInfo(version, "/data/app/${ecosystem.installedPackageName}/base.apk")
            }
            every { packageManager.getPackageArchiveInfo(any<String>(), any<Int>()) } answers {
                archiveVersions[File(firstArg<String>()).absolutePath]?.let { packageInfo(it, sourceDir = null) }
            }
        }

        fun installSystem(versionCode: Int) {
            systemVersion = versionCode
        }

        fun systemPackageStillInstalled(): Boolean = systemVersion != null

        fun writeManagedArchive(versionCode: Int) {
            val target = File(
                File(File(File(filesDir, "extensions"), ecosystem.dir), ecosystem.installedPackageName),
                "${ecosystem.installedPackageName}.apk",
            )
            target.parentFile!!.mkdirs()
            target.writeText("managed archive v$versionCode")
            archiveVersions[target.absolutePath] = versionCode
        }

        fun storeManagedUpdate(versionCode: Int) {
            val download = File(downloads, "update-$versionCode.apk").apply { writeText("sideloaded v$versionCode") }
            val stored = LocalApkExtensionSupport.storeManagedApk(
                context = context,
                ecosystem = ecosystem.dir,
                packageName = ecosystem.installedPackageName,
                sourceFile = download,
            )
            archiveVersions[stored.absolutePath] = versionCode
        }

        private fun packageInfo(versionCode: Int, sourceDir: String?): PackageInfo {
            val values = mapOf<String, Any>(ecosystem.sourceClassKey to ecosystem.sourceClass)
            val metaData = mockk<Bundle>()
            every { metaData.containsKey(any()) } answers { firstArg<String>() in values }
            every { metaData.getString(any()) } answers { values[firstArg()] as? String }
            every { metaData.get(any()) } answers { values[firstArg()] }
            every { metaData.getInt(any(), any()) } answers { (values[firstArg()] as? Int) ?: secondArg() }
            every { metaData.getBoolean(any(), any()) } answers { (values[firstArg()] as? Boolean) ?: secondArg() }
            every { metaData.keySet() } returns values.keys
            return PackageInfo().apply {
                packageName = ecosystem.installedPackageName
                versionName = ecosystem.versionName(versionCode.toLong())
                @Suppress("DEPRECATION")
                this.versionCode = versionCode
                reqFeatures = arrayOf(FeatureInfo().apply { name = ecosystem.feature })
                applicationInfo = ApplicationInfo().apply {
                    packageName = ecosystem.installedPackageName
                    this.metaData = metaData
                    this.sourceDir = sourceDir
                }
            }
        }

        fun newLoader(): LoaderUnderTest = when (ecosystem) {
            Ecosystem.MIHON -> mihonLoader()
            Ecosystem.ANIYOMI -> aniyomiLoader()
            Ecosystem.TSUNDOKU -> tsundokuLoader()
        }

        private fun mihonLoader(): LoaderUnderTest {
            val bridge = mockk<Lazy<KotoInjektBridge>> { every { get() } returns mockk(relaxed = true) }
            val loader = MihonExtensionLoader(context, bridge, mockk<AppSettings>(relaxed = true))
            return object : LoaderUnderTest {
                override suspend fun loadAll() = loader.loadExtensions(context).map(::mihon)
                override suspend fun loadOne(packageName: String) =
                    loader.loadExtension(context, packageName)?.let(::mihon)
                private fun mihon(result: MihonLoadResult) = when (result) {
                    is MihonLoadResult.Success -> Loaded(result.pkgName, result.versionCode, result.isManagedLocal)
                    else -> fail("Mihon load failed: $result")
                }
            }
        }

        private fun aniyomiLoader(): LoaderUnderTest {
            val bridge = mockk<Lazy<KotoAniyomiInjektBridge>> { every { get() } returns mockk(relaxed = true) }
            val loader = AniyomiExtensionLoader(context, bridge, mockk<AppSettings>(relaxed = true))
            return object : LoaderUnderTest {
                override suspend fun loadAll() = loader.loadExtensions(context).map(::aniyomi)
                override suspend fun loadOne(packageName: String) =
                    loader.loadExtension(context, packageName)?.let(::aniyomi)
                private fun aniyomi(result: AniyomiLoadResult) = when (result) {
                    is AniyomiLoadResult.Success -> Loaded(result.pkgName, result.versionCode, result.isManagedLocal)
                    else -> fail("Aniyomi load failed: $result")
                }
            }
        }

        private fun tsundokuLoader(): LoaderUnderTest {
            val bridge = mockk<Lazy<KotoInjektBridge>> { every { get() } returns mockk(relaxed = true) }
            // Production accessors stage the APK into the code cache; the class loader is the test
            // classpath because there is no dex to open off-device.
            val accessors = object : TsundokuApkAccessors {
                override fun prepareApkPath(context: Context, ecosystem: String, pkgName: String, sourcePath: String) =
                    LocalApkExtensionSupport.prepareLoadableApkPath(context, ecosystem, pkgName, sourcePath)

                override fun createClassLoader(dexPath: String, nativeLibDir: String?, parent: ClassLoader) = parent
            }
            val loader = TsundokuExtensionLoader(context, bridge, accessors)
            return object : LoaderUnderTest {
                override suspend fun loadAll() = loader.loadExtensions(context).map(::tsundoku)
                override suspend fun loadOne(packageName: String) =
                    loader.loadExtension(context, packageName)?.let(::tsundoku)
                private fun tsundoku(result: TsundokuLoadResult) = when (result) {
                    is TsundokuLoadResult.Success -> Loaded(result.pkgName, result.versionCode, result.isManagedLocal)
                    else -> fail("Tsundoku load failed: $result", (result as? TsundokuLoadResult.Error)?.exception)
                }
            }
        }
    }

    @Test
    fun `managed copy is not reported when only the system copy exists`() {
        val device = FakeDevice(root, Ecosystem.MIHON)
        device.installSystem(versionCode = 4)

        val all = runBlocking { device.newLoader().loadAll() }

        assertEquals(1, all.size)
        assertFalse(all.single().isManagedLocal)
    }
}
