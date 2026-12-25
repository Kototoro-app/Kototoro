package org.skepsun.kototoro.desktop.app

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.skepsun.kototoro.core.db.entity.JsonSourceType
import org.skepsun.kototoro.desktop.runtime.DesktopJsonSource
import org.skepsun.kototoro.desktop.runtime.DesktopRepository
import org.skepsun.kototoro.desktop.runtime.DesktopRepositoryCatalog
import org.skepsun.kototoro.desktop.runtime.DesktopRuntime
import org.skepsun.kototoro.extensions.repo.ExtensionStoreIndex
import org.skepsun.kototoro.extensions.repo.ExternalExtensionType
import org.skepsun.kototoro.sync.google.data.model.GoogleDriveSyncSnapshot
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionPackage
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionRepo
import org.skepsun.kototoro.sync.google.data.model.SyncJsonSource
import org.skepsun.kototoro.sync.google.data.model.SyncSourceState
import java.io.IOException
import java.nio.file.Path

class DesktopDriveExtensionsTest {
    @TempDir lateinit var directory: Path

    private class Host(private val offered: Set<String> = emptySet()) : DesktopDriveExtensionHost {
        val repositories = mutableListOf<String>()
        val packages = mutableMapOf<String, String>()
        val json = mutableListOf<DesktopJsonSource>()
        val switches = mutableMapOf<String, Boolean>()
        var offline = false
        var brokenPayloads = emptySet<String>()

        override fun repositoryUrls() = repositories.toList()
        override suspend fun fetchRepository(address: String): DesktopRepositoryCatalog {
            if (offline) throw IOException("offline")
            val url = if (address.endsWith("/index.pb")) address else "$address/index.pb"
            if (url !in repositories) repositories += url
            return DesktopRepositoryCatalog(DesktopRepository(url, "Repo", "key"), offered.map {
                ExtensionStoreIndex.Extension(it, it, ExtensionStoreIndex.Resources("a.apk", "", ""), "1.4", 1, "1",
                    ExtensionStoreIndex.ContentWarning.SAFE, emptyList())
            })
        }
        override fun isInstalled(extension: SyncExtensionPackage) = extension.packageId in packages
        override suspend fun installPayload(extension: SyncExtensionPackage, bytes: ByteArray): List<String> {
            if (extension.packageId in brokenPayloads) throw IOException("cannot convert")
            packages[extension.packageId] = "payload"
            return listOf("SRC_${extension.packageId}")
        }
        override suspend fun installFromRepository(catalog: DesktopRepositoryCatalog, packageId: String): List<String> {
            packages[packageId] = "repository"
            return listOf("SRC_$packageId")
        }
        override fun jsonSourceIds() = json.mapTo(HashSet()) { it.id }
        override suspend fun addJsonSources(sources: List<DesktopJsonSource>) { json += sources }
        override fun setSourcesEnabled(names: Collection<String>, enabled: Boolean) {
            names.forEach { switches[it] = enabled }
        }
    }

    private fun extension(id: String, kind: String = "mihon", payload: String? = "YQ==") = SyncExtensionPackage(
        packageId = id, name = id, kind = kind, versionCode = 1, payloadBase64 = payload,
        isPayloadIncluded = payload != null, sizeBytes = if (payload == null) 6_000_000 else 1)

    private fun repository(url: String, type: ExternalExtensionType = ExternalExtensionType.MIHON) =
        SyncExtensionRepo(type, url, "Repo $type")

    private fun cms(id: String, type: Int) = SyncJsonSource(id, id, JsonSourceType.TVBOX,
        """{"site":{"key":"$id","name":"$id","type":$type,"api":"https://cms.invalid/api"}}""", isEnabled = false)

    private fun check(name: String, block: suspend (DesktopRuntime) -> Unit) = runBlocking {
        DesktopRuntime.open(directory.resolve(name)).use { block(it) }
    }

    private fun restore(runtime: DesktopRuntime, host: Host) =
        DesktopDriveExtensionRestore(host, runtime.preferences.open("desktop_google_drive"))

    @Test
    fun `an empty computer receives repositories packages and JSON sources with their switches`() = check("fresh") { runtime ->
        val host = Host()
        val result = restore(runtime, host).restore(GoogleDriveSyncSnapshot(
            repositories = listOf(repository("https://repo.invalid/a"),
                repository("https://repo.invalid/ireader", ExternalExtensionType.IREADER)),
            extensions = listOf(extension("on"), extension("off", "ANIYOMI"), extension("novel", "ireader")),
            jsonSources = listOf(cms("JSON_TVBOX_1", 1), cms("JSON_TVBOX_2", 3),
                SyncJsonSource("JSON_JS_1", "js", JsonSourceType.JS, "{}")),
            sourceStates = listOf(SyncSourceState("SRC_on", true), SyncSourceState("SRC_off", false),
                SyncSourceState("UNRELATED", false)),
        ))
        assertEquals(DesktopDriveRestoreResult(changed = true, failed = emptyList()), result)
        assertEquals(listOf("https://repo.invalid/a/index.pb"), host.repositories)
        assertEquals(mapOf("on" to "payload", "off" to "payload"), host.packages)
        assertEquals(listOf("JSON_TVBOX_1"), host.json.map { it.id })
        assertEquals(mapOf("SRC_on" to true, "SRC_off" to false, "JSON_TVBOX_1" to false), host.switches)
    }

    @Test
    fun `items removed here stay removed while a removal and reinstall elsewhere brings a package back`() =
        check("removed") { runtime ->
            val host = Host()
            val snapshot = GoogleDriveSyncSnapshot(repositories = listOf(repository("https://repo.invalid/a")),
                extensions = listOf(extension("one")), jsonSources = listOf(cms("JSON_TVBOX_1", 1)))
            restore(runtime, host).restore(snapshot)
            host.repositories.clear(); host.packages.clear(); host.json.clear()
            assertEquals(DesktopDriveRestoreResult(false, emptyList()), restore(runtime, host).restore(snapshot))
            assertTrue(host.repositories.isEmpty() && host.packages.isEmpty() && host.json.isEmpty())

            restore(runtime, host).restore(GoogleDriveSyncSnapshot(
                extensions = listOf(SyncExtensionPackage.tombstone("mihon", "one", 10))))
            assertTrue(restore(runtime, host).restore(snapshot).changed)
            assertEquals(setOf("one"), host.packages.keys)
        }

    @Test
    fun `packages without a usable copy come from the repositories and failures are retried`() = check("retry") { runtime ->
        val host = Host(offered = setOf("large", "broken")).apply { brokenPayloads = setOf("broken"); offline = true }
        val snapshot = GoogleDriveSyncSnapshot(repositories = listOf(repository("https://repo.invalid/a")),
            extensions = listOf(extension("large", payload = null), extension("broken"), extension("nowhere", payload = null)))
        assertEquals(DesktopDriveRestoreResult(false, listOf("Repo MIHON", "large", "broken", "nowhere")),
            restore(runtime, host).restore(snapshot))
        host.offline = false
        assertEquals(DesktopDriveRestoreResult(true, listOf("nowhere")), restore(runtime, host).restore(snapshot))
        assertEquals(mapOf("large" to "repository", "broken" to "repository"), host.packages)
    }
}
