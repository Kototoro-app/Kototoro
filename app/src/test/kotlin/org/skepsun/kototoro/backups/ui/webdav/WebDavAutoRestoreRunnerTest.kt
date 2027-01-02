package org.skepsun.kototoro.backups.ui.webdav

import android.content.Context
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.backups.data.BackupRepository
import org.skepsun.kototoro.backups.data.model.BackupEdition
import org.skepsun.kototoro.backups.data.model.BackupIndex
import org.skepsun.kototoro.backups.domain.BackupFlowPolicy
import org.skepsun.kototoro.backups.domain.BackupSection
import org.skepsun.kototoro.backups.domain.BackupWebDavRestoreCoordinator
import org.skepsun.kototoro.backups.domain.BackupWebDavUploadCoordinator
import org.skepsun.kototoro.backups.domain.ownBackupEdition
import org.skepsun.kototoro.backups.ui.periodical.BackupFileInfo
import org.skepsun.kototoro.backups.ui.periodical.RemoteNamespace
import org.skepsun.kototoro.backups.ui.periodical.WebDavBackupUploader
import org.skepsun.kototoro.backups.webdav.WebDavBackupCatalog
import org.skepsun.kototoro.backups.webdav.WebDavResource
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.util.CompositeResult
import java.io.File
import java.io.IOException
import java.util.Date
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Runs in both flavors: "own" and "other" swap with the edition under test. */
class WebDavAutoRestoreRunnerTest {

    @TempDir
    lateinit var directory: File

    @TempDir
    lateinit var stateDirectory: File

    private class Restored(
        val sections: Set<BackupSection>,
        val mode: BackupRepository.RestoreMode,
        val appId: String,
    )

    private val own = ownBackupEdition
    private val other = BackupEdition.entries.single { it != own }
    private val settings = mockk<AppSettings>(relaxed = true) {
        every { isBackupWebDavUploadEnabled } returns true
        every { isBackupWebDavAutoRestoreEnabled } returns true
        // The periodical upload is not due.
        every { periodicalBackupFrequencyMillis } returns Long.MAX_VALUE / 2
        every { backupWebDavLastUploadTime } returns 1L
        every { backupWebDavServerUrl } returns "https://fixture.test/"
        every { backupWebDavUsername } returns "fixture"
        every { backupWebDavPassword } returns "fixture-password"
    }
    private val uploads = mockk<BackupWebDavUploadCoordinator>(relaxed = true)
    private val restores = mockk<BackupWebDavRestoreCoordinator>(relaxed = true)
    private val remote = LinkedHashMap<BackupFileInfo, () -> ByteArray>()
    private val restored = mutableListOf<Restored>()
    private var failingAppId: String? = null

    private val uploader = mockk<WebDavBackupUploader>().also {
        coEvery { it.listAllBackupFiles() } answers { remote.keys.toList() }
        coEvery { it.downloadBackup(any(), any(), any()) } answers {
            secondArg<File>().writeBytes(remote.entries.single { (info) -> info.name == firstArg() }.value())
        }
    }
    private val repository = mockk<BackupRepository>(relaxed = true).also {
        every { it.resolveRestoreSemanticContext(any()) } returns BackupRepository.RestoreSemanticContext(3, 4)
        coEvery { it.restoreBackup(any(), any(), any(), any(), any(), any(), any(), any()) } answers {
            val zip = firstArg<ZipInputStream>()
            zip.nextEntry
            val appId = zip.readBytes().decodeToString().substringAfter("app_id\":\"").substringBefore('"')
            if (appId == failingAppId) throw IllegalStateException("broken content")
            restored += Restored(secondArg(), arg(3), appId)
            BackupRepository.RestoreBackupResult(CompositeResult.success(), false, null as BackupIndex?)
        }
    }

    private fun run() = runBlocking {
        val context = mockk<Context>(relaxed = true) {
            every { cacheDir } returns directory
            every { noBackupFilesDir } returns stateDirectory
        }
        WebDavAutoRestoreRunner(
            context, settings, repository, uploader, restores, uploads, BackupFlowPolicy(settings),
            WebDavSyncState(context, settings),
        ).run()
    }

    @Test
    fun `both editions are merged and one upload follows`() {
        put(own, version = 7)
        put(other, version = 90)

        run()

        assertEquals(listOf(appId(own), appId(other)), restored.map { it.appId })
        assertTrue(restored.all { it.mode == BackupRepository.RestoreMode.MERGE })
        assertTrue(BackupSection.SETTINGS in restored[0].sections)
        for (section in listOf(BackupSection.SETTINGS, BackupSection.SETTINGS_READER_GRID,
            BackupSection.EXTENSION_REPOS, BackupSection.EXTENSION_GROUPS, BackupSection.SOURCES)) {
            assertFalse(section in restored[1].sections, section.name)
        }
        verify(exactly = 1) { restores.commitAutoRestore(7, any(), any()) }
        verify(exactly = 1) { restores.commitAutoRestore(null, any(), any()) }
        coVerify(exactly = 1) { uploads.uploadAndCommit(any(), any(), any()) }
        verify(exactly = 1) { settings.backupWebDavLastAutoRestoreCheckTime = any() }
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `the other edition alone is enough`() {
        put(other, version = 90)
        run()
        assertEquals(listOf(appId(other)), restored.map { it.appId })
        verify(exactly = 1) { restores.commitAutoRestore(null, any(), any()) }
        coVerify(exactly = 1) { uploads.uploadAndCommit(any(), any(), any()) }
    }

    @Test
    fun `a damaged backup of either edition does not block the other`() {
        for (damaged in BackupEdition.entries) {
            remote.clear(); restored.clear()
            stateDirectory.listFiles().orEmpty().forEach { it.delete() }
            put(own, 7); put(other, 90)
            val info = remote.keys.single { it.namespace == namespace(damaged) }
            remote[info] = { "not a zip".toByteArray().let { bytes -> brokenArchive(bytes) } }
            assertEquals(damaged == own, runCatching { run() }.isFailure)
            assertEquals(listOf(appId(BackupEdition.entries.single { it != damaged })), restored.map { it.appId })
        }
        // Over this app's own damaged backup nothing is uploaded.
        coVerify(exactly = 1) { uploads.uploadAndCommit(any(), any(), any()) }
        verify(exactly = 1) { settings.backupWebDavLastAutoRestoreCheckTime = any() }
    }

    @Test
    fun `an unreachable own backup is retried and never shadowed by an upload`() {
        put(own, 7); put(other, 90)
        remote[remote.keys.single { it.namespace == namespace(own) }] = { throw IOException("offline") }

        assertTrue(runCatching { run() }.exceptionOrNull() is IOException)

        assertEquals(listOf(appId(other)), restored.map { it.appId })
        coVerify(exactly = 0) { uploads.uploadAndCommit(any(), any(), any()) }
        verify(exactly = 0) { settings.backupWebDavLastAutoRestoreCheckTime = any() }
    }

    @Test
    fun `a failing restore of the other edition leaves this one's cycle intact`() {
        put(own, 7); put(other, 90)
        failingAppId = appId(other)
        run()
        assertEquals(listOf(appId(own)), restored.map { it.appId })
        coVerify(exactly = 1) { uploads.uploadAndCommit(any(), any(), any()) }
        verify(exactly = 1) { settings.backupWebDavLastAutoRestoreCheckTime = any() }
    }

    @Test
    fun `an empty server settles the day without an upload`() {
        run()
        verify(exactly = 1) { settings.backupWebDavLastAutoRestoreCheckTime = any() }
        coVerify(exactly = 0) { uploads.uploadAndCommit(any(), any(), any()) }
    }

    @Test
    fun `early Pure uploads under the full app's name are told apart by application id`() = runBlocking {
        val files = listOf(
            info("kototoro-v3-work-v3-c.zip", 3, RemoteNamespace.V3) to BackupEdition.PURE,
            info("kototoro-v3-work-v2-b.zip", 2, RemoteNamespace.V3) to BackupEdition.FULL,
            info("kototoro-v3-work-v1-a.zip", 1, RemoteNamespace.V3) to BackupEdition.FULL,
        )
        files.forEach { (info, edition) -> remote[info] = { archive(appId(edition)) } }
        val backups = WebDavEditionBackups(
            createFile = { File.createTempFile("webdav", ".zip", directory) },
            download = { info, file -> file.writeBytes(remote.getValue(info)()) },
        )

        val latestFull = backups.newestFor(BackupEdition.FULL, remote.keys.toList(), includeOldGenerations = true)!!
        assertEquals("kototoro-v3-work-v2-b.zip", latestFull.info.name)
        latestFull.delete()
        val latestPure = backups.newestFor(BackupEdition.PURE, remote.keys.toList(), includeOldGenerations = true)!!
        assertEquals("kototoro-v3-work-v3-c.zip", latestPure.info.name)
        latestPure.delete()
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `early Pure uploads never bring their settings to the full app`() {
        listOf(BackupEdition.FULL, BackupEdition.PURE).forEachIndexed { index, edition ->
            remote[info("kototoro-v3-work-v$index-x.zip", index, RemoteNamespace.V3)] = { archive(appId(edition)) }
        }
        run()
        assertEquals(BackupEdition.entries.map(::appId).toSet(), restored.map { it.appId }.toSet())
        assertEquals(listOf(appId(own)), restored.filter { BackupSection.SETTINGS in it.sections }.map { it.appId })
    }

    @Test
    fun `latest falls back to the other edition only when this one has no backup`() = runBlocking {
        val backups = WebDavEditionBackups(
            createFile = { File.createTempFile("webdav", ".zip", directory) },
            download = { info, file -> file.writeBytes(remote.getValue(info)()) },
        )
        put(BackupEdition.FULL, 1)
        assertEquals(BackupEdition.FULL, backups.newestFor(BackupEdition.PURE, remote.keys.toList(), false)?.edition)
        put(BackupEdition.PURE, 1)
        for (edition in BackupEdition.entries) {
            assertEquals(edition, backups.newestFor(edition, remote.keys.toList(), false)?.edition)
        }
    }

    @Test
    fun `backups of the same second are restored and cleaned up in one order`() {
        val names = listOf("kototoro-v3-work-v9-a.zip", "kototoro-v3-work-v9-b.zip", "kototoro-v3-work-v10-a.zip")
        for (answer in listOf(names, names.reversed())) {
            val cleanup = WebDavBackupCatalog.classify(answer.map { WebDavResource(it, 1000L, 1) })
            val restore = answer.map { name ->
                info(name, checkNotNull(cleanup.single { it.name == name }.dataVersion), RemoteNamespace.V3)
                    .copy(lastModified = Date(1000L))
            }.newestIn(RemoteNamespace.V3)
            assertEquals(names.reversed(), restore.map { it.name })
            assertEquals(cleanup.map { it.name }, restore.map { it.name })
        }
    }

    private fun put(edition: BackupEdition, version: Int) {
        val info = info("${edition.name}-$version", version, namespace(edition))
        remote[info] = { archive(appId(edition)) }
    }

    private fun info(name: String, version: Int, namespace: RemoteNamespace) =
        BackupFileInfo(name, Date(version * 1000L), 1, version, namespace.writerGeneration, namespace)

    private fun namespace(edition: BackupEdition) =
        if (edition == BackupEdition.PURE) RemoteNamespace.PURE else RemoteNamespace.V3

    private fun appId(edition: BackupEdition) =
        if (edition == BackupEdition.PURE) "org.skepsun.kototoro.pure" else "org.skepsun.kototoro"

    private fun archive(appId: String): ByteArray = zip(
        BackupSection.INDEX to """[{"app_id":"$appId","app_version":1,"semantic_schema_version":4,"created_at":1}]""",
    )

    /** An archive cut off in transit or by the server. */
    private fun brokenArchive(noise: ByteArray): ByteArray {
        val bytes = zip(BackupSection.INDEX to "[]", BackupSection.CONTENTS to "x".repeat(4096) + noise.decodeToString())
        return bytes.copyOf(bytes.size / 2)
    }

    private fun zip(vararg entries: Pair<BackupSection, String>): ByteArray = java.io.ByteArrayOutputStream().also {
        ZipOutputStream(it).use { zip ->
            for ((section, text) in entries) {
                zip.putNextEntry(ZipEntry(section.entryName))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
    }.toByteArray()
}
