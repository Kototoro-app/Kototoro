@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package org.skepsun.kototoro.desktop.app

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.protobuf.ProtoBuf
import org.skepsun.kototoro.extensions.repo.ExtensionStoreIndex
import org.skepsun.kototoro.extensions.repo.ExternalExtensionType
import org.skepsun.kototoro.source.host.MihonJarInspector
import org.skepsun.kototoro.sync.google.data.model.GoogleDriveSyncSnapshot
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionPackage
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionRepo
import org.skepsun.kototoro.sync.google.data.model.SyncSourceState
import org.skepsun.kototoro.sync.google.domain.GoogleDriveSyncCodec
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64

/** A synced snapshot on an empty data root: the real session reads the repository and loads the package copy. */
internal object DesktopDriveExtensionsProbe {
    fun run(args: Array<String>) {
        val jar = Path.of(args[2])
        val metadata = MihonJarInspector().inspect(jar)
        val index = ProtoBuf.encodeToByteArray(ExtensionStoreIndex.serializer(), ExtensionStoreIndex("Drive repository",
            "FIX", "fixture-key", ExtensionStoreIndex.Contact("https://fixture.invalid"),
            ExtensionStoreIndex.ExtensionList(listOf(ExtensionStoreIndex.Extension("Fixture", metadata.packageName,
                ExtensionStoreIndex.Resources("plugin.apk", "icon.png", "plugin.jar"), metadata.extensionLib,
                metadata.versionCode, metadata.versionName, ExtensionStoreIndex.ContentWarning.SAFE, emptyList())))))
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/repo/index.pb") { exchange ->
                exchange.sendResponseHeaders(200, index.size.toLong()); exchange.responseBody.use { it.write(index) }
            }
            start()
        }
        try {
            val base = "http://127.0.0.1:${server.address.port}/repo"
            val bytes = Files.readAllBytes(jar)
            fun snapshot(vararg states: SyncSourceState) = GoogleDriveSyncCodec.decode(GoogleDriveSyncCodec.encode(
                GoogleDriveSyncSnapshot(
                    deviceId = "phone",
                    repositories = listOf(SyncExtensionRepo(ExternalExtensionType.MIHON, base, "Drive repository")),
                    sourceStates = states.toList(),
                    extensions = listOf(SyncExtensionPackage(metadata.packageName, "Fixture", "mihon",
                        versionCode = metadata.versionCode, sizeBytes = bytes.size.toLong(),
                        payloadBase64 = Base64.getEncoder().encodeToString(bytes), isPayloadIncluded = true)),
                )))
            runBlocking {
                DesktopSession.open(Path.of(args[1])).use { session ->
                    check(session.installedEntries().isEmpty() && session.repositories.saved().isEmpty())
                    fun restore() = DesktopDriveExtensionRestore(DesktopSessionDriveExtensions(session),
                        session.storage.preferences.open("desktop_google_drive"))
                    val first = restore().restore(snapshot())
                    check(first == DesktopDriveRestoreResult(true, emptyList())) { "unexpected result: $first" }
                    check(session.repositories.saved().single().indexUrl == "$base/index.pb")
                    val entry = session.installedEntries().single()
                    check(entry.id == metadata.packageName && entry.sourceNames.isNotEmpty())
                    check(session.sourceListings().map { it.source.name }.containsAll(entry.sourceNames))
                    check(session.disabledSources().isEmpty())

                    // Removing the package here is respected by the next sync.
                    session.uninstall(entry)
                    check(!restore().restore(snapshot()).changed && session.installedEntries().isEmpty())

                    // Connecting another account starts over; the phone's switch comes along.
                    session.storage.preferences.open("desktop_google_drive").edit(
                        org.skepsun.kototoro.core.source.SourcePreferenceEdit(
                            changes = mapOf(DesktopDriveExtensionRestore.SEEN_KEY to null)))
                    val off = entry.sourceNames.first()
                    check(restore().restore(snapshot(SyncSourceState(off, false))).changed)
                    check(session.disabledSources() == setOf(off)) { "disabled: ${session.disabledSources()}" }
                }
            }
        } finally { server.stop(0) }
        println("DESKTOP_UI_OK=${args[0]}")
    }
}
