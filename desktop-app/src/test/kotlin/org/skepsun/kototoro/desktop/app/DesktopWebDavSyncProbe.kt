@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package org.skepsun.kototoro.desktop.app

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.protobuf.ProtoBuf
import org.skepsun.kototoro.backups.domain.BackupSection
import org.skepsun.kototoro.core.source.SourcePreferenceEdit
import org.skepsun.kototoro.desktop.runtime.DesktopExtensionExport
import org.skepsun.kototoro.desktop.runtime.DesktopExtensionGroups
import org.skepsun.kototoro.desktop.runtime.DesktopExtensionPackage
import org.skepsun.kototoro.desktop.runtime.DesktopExtensionRepo
import org.skepsun.kototoro.desktop.runtime.DesktopLibraryBackup
import org.skepsun.kototoro.extensions.repo.ExtensionStoreIndex
import org.skepsun.kototoro.source.host.MihonJarInspector
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** WebDAV backups with extensions, on the real session: a local server is both the backup directory and the repository. */
internal object DesktopWebDavSyncProbe {
    private const val PAUSE_LIMIT = 30_000L

    fun run(args: Array<String>) {
        val jar = Path.of(args[2])
        val metadata = MihonJarInspector().inspect(jar)
        val index = ProtoBuf.encodeToByteArray(ExtensionStoreIndex.serializer(), ExtensionStoreIndex("Repository",
            "FIX", "fixture-key", ExtensionStoreIndex.Contact("https://fixture.invalid"),
            ExtensionStoreIndex.ExtensionList(listOf(ExtensionStoreIndex.Extension("Fixture", metadata.packageName,
                ExtensionStoreIndex.Resources("plugin.apk", "icon.png", "plugin.jar"), metadata.extensionLib,
                metadata.versionCode, metadata.versionName, ExtensionStoreIndex.ContentWarning.SAFE, emptyList())))))
        val dav = FakeWebDav()
        val indexReads = AtomicInteger()
        val downloads = AtomicInteger()
        val threads = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = threads
            createContext("/repo/index.pb") { it.answer(200, index); indexReads.incrementAndGet() }
            createContext("/repo/plugin.jar") { downloads.incrementAndGet(); it.answer(200, Files.readAllBytes(jar)) }
            createContext("/a/") { it.answerFrom(dav) }
            start()
        }
        try {
            val address = "http://127.0.0.1:${server.address.port}"
            val repository = "$address/repo/index.pb"
            val settings = DesktopWebDavSettings(serverUrl = address, remotePath = "a", username = "me", password = "x",
                autoRestore = true, keepLocalCopy = false)
            fun groups(enabled: List<String>, disabled: List<String>) = DesktopExtensionGroups.encode(DesktopExtensionExport(
                id = "phone", name = "Phone", createdAt = 1, repos = listOf(DesktopExtensionRepo("MIHON", repository, "Repository")),
                packages = listOf(DesktopExtensionPackage(metadata.packageName, "mihon", versionCode = metadata.versionCode)),
                enabledSources = enabled, disabledSources = disabled, jarPriority = emptyList(),
            ))
            runBlocking {
                val session = DesktopSession.open(Path.of(args[1]))
                suspend fun archive(groups: String? = null): ByteArray {
                    val file = Path.of(args[1]).resolve("archive.zip")
                    DesktopLibraryBackup(session.storage.database).export(file)
                    return Files.readAllBytes(file).also { Files.delete(file) }
                        .withSections(if (groups == null) emptyMap() else mapOf(BackupSection.EXTENSION_GROUPS to groups))
                }
                suspend fun sourceNames(): List<String> {
                    val catalog = session.repositories.fetch(repository)
                    session.installExtension(catalog, catalog.extensions.single(), enableSources = true)
                    val entry = session.installedEntries().single()
                    session.uninstall(entry)
                    check(session.installedEntries().isEmpty() && session.disabledSources().isEmpty())
                    return entry.sourceNames
                }
                when (args[0]) {
                    "webdav-sync-switches" -> session.use {
                        val names = sourceNames()
                        dav.put(FakeWebDav.name(), archive(groups(names.drop(1), names.take(1))))
                        dav.put(FakeWebDav.name(), archive(groups(names, emptyList())))
                        val operations = DesktopWebDavOperations(session.storage,
                            DesktopLibraryBackup(session.storage.database, DesktopExtensionBackupBridge(session)))
                        operations.settings(settings)
                        val result = operations.autoRestore()
                        check(result is DesktopAutoRestore.Restored && result.names.size == 2) { "unexpected result: $result" }
                        check(session.installedEntries().size == 1)
                        check(session.disabledSources().isEmpty()) { "switched off: ${session.disabledSources()}" }
                        operations.close()
                    }
                    "webdav-sync-install" -> session.use {
                        val names = sourceNames()
                        val catalog = session.repositories.fetch(repository)
                        val lock = Mutex()
                        var summary: ExtensionRestoreSummary? = null
                        val bridge = DesktopExtensionBackupBridge(session, { summary = it }, installLock = lock)
                        val old = Json.parseToJsonElement(groups(emptyList(), names)).jsonArray.map { it.jsonObject }
                        val reads = indexReads.get()
                        val before = downloads.get()
                        withTimeout(PAUSE_LIMIT) {
                            lateinit var restore: kotlinx.coroutines.Deferred<Unit>
                            // The user installs the same package while the restore is still reading the repository.
                            lock.withLock {
                                restore = async { bridge.restore(old, keepsLocal = true) }
                                while (indexReads.get() == reads) delay(20)
                                session.installExtension(catalog, catalog.extensions.single(), enableSources = true)
                            }
                            restore.await()
                        }
                        check(downloads.get() - before == 1) { "installed ${downloads.get() - before} times" }
                        check(session.disabledSources().isEmpty()) { "switched off: ${session.disabledSources()}" }
                        check(summary == ExtensionRestoreSummary(0, emptyList())) { "unexpected summary: $summary" }
                    }
                    "webdav-sync-pause" -> {
                        val whole = archive()
                        val bad = FakeWebDav.name()
                        dav.put(FakeWebDav.name(), whole)
                        dav.put(bad, whole.copyOf(whole.size / 2))
                        session.storage.preferences.open("desktop_webdav").edit(SourcePreferenceEdit(changes = settings.toPreferences()))
                        val controller = DesktopController(session)
                        try {
                            withTimeout(PAUSE_LIMIT) { controller.webDavUi.first { it.problem != null } }
                            controller.webDavRefresh().join()
                            check(dav.count("PUT") == 0)
                            controller.webDavDelete(controller.webDavUi.value.files.single { it.name == bad }).join()
                            withTimeout(PAUSE_LIMIT) { controller.webDavUi.first { it.problem == null } }
                            check(dav.count("PUT") == 1) { dav.requests.toString() }
                        } finally { controller.shutdown() }
                    }
                    else -> error("unknown probe ${args[0]}")
                }
            }
        } finally {
            server.stop(0)
            threads.shutdownNow()
            dav.close()
        }
        println("DESKTOP_UI_OK=${args[0]}")
    }

    private fun HttpExchange.answer(status: Int, bytes: ByteArray = ByteArray(0)) {
        sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isEmpty()) close() else responseBody.use { it.write(bytes) }
    }

    private fun HttpExchange.answerFrom(dav: FakeWebDav) {
        val name = requestURI.path.substringAfterLast('/')
        val body = requestBody.readBytes()
        dav.requests += "$requestMethod a/$name"
        when (requestMethod) {
            "PROPFIND" -> answer(207, dav.listing("a").toByteArray())
            "GET" -> if (name in dav.names()) answer(200, dav.bytes(name)) else answer(404)
            "PUT" -> { dav.put(name, body); answer(201) }
            "DELETE" -> { dav.remove(name); answer(204) }
            else -> answer(405)
        }
    }
}
