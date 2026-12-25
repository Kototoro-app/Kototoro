package org.skepsun.kototoro.desktop.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.skepsun.kototoro.core.db.entity.JsonSourceType
import org.skepsun.kototoro.core.source.SourcePreferenceEdit
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import org.skepsun.kototoro.core.source.SourcePreferences
import org.skepsun.kototoro.desktop.runtime.DesktopExtensionFiles
import org.skepsun.kototoro.desktop.runtime.DesktopJsonSource
import org.skepsun.kototoro.desktop.runtime.DesktopRepositoryCatalog
import org.skepsun.kototoro.extensions.repo.ExternalExtensionType
import org.skepsun.kototoro.sync.google.data.model.GoogleDriveSyncSnapshot
import org.skepsun.kototoro.sync.google.data.model.MAX_SYNC_PACKAGE_SIZE_BYTES
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionPackage
import org.skepsun.kototoro.sync.google.data.model.SyncExtensionRepo
import org.skepsun.kototoro.sync.google.data.model.SyncJsonSource
import org.skepsun.kototoro.tvbox.MacCmsSourceRuntime
import org.skepsun.kototoro.tvbox.TvBoxStoredConfig
import java.nio.file.Files
import java.util.Base64

/** What the restore needs from this host; the session implements it, and tests replace it. */
internal interface DesktopDriveExtensionHost {
    fun repositoryUrls(): List<String>
    suspend fun fetchRepository(address: String): DesktopRepositoryCatalog
    fun isInstalled(extension: SyncExtensionPackage): Boolean

    /** Both installs return the names of the sources the package brought. */
    suspend fun installPayload(extension: SyncExtensionPackage, bytes: ByteArray): List<String>
    suspend fun installFromRepository(catalog: DesktopRepositoryCatalog, packageId: String): List<String>
    fun jsonSourceIds(): Set<String>
    suspend fun addJsonSources(sources: List<DesktopJsonSource>)
    fun setSourcesEnabled(names: Collection<String>, enabled: Boolean)
}

/** [failed] names what could not be restored; it is tried again on the next sync. */
internal data class DesktopDriveRestoreResult(val changed: Boolean, val failed: List<String>)

/**
 * Brings the repositories, imported JSON sources and extension packages of a synced Drive snapshot to this computer.
 *
 * Only missing items are added. An item this computer once had and the user removed here stays removed: [preferences]
 * remembers what was present after a sync, because Drive keeps listing it for the other devices. Kinds without a
 * desktop runtime (IReader, LNReader, JS, TVBox spiders) are left in the cloud untouched.
 */
internal class DesktopDriveExtensionRestore(
    private val host: DesktopDriveExtensionHost,
    private val preferences: SourcePreferences,
    private val installLock: Mutex = Mutex(),
) {
    suspend fun restore(snapshot: GoogleDriveSyncSnapshot): DesktopDriveRestoreResult = withContext(Dispatchers.IO) {
        val seen = (preferences.snapshot()[SEEN_KEY] as? SourcePreferenceValue.TextSet)?.values.orEmpty().toMutableSet()
        val failed = LinkedHashSet<String>()
        val restoredSources = mutableListOf<String>()
        var changed = false

        /** Runs [add] for an item that is neither here nor removed here by the user. */
        suspend fun item(key: String, label: String, present: Boolean, add: suspend () -> Unit) {
            currentCoroutineContext().ensureActive()
            if (!present) {
                if (key in seen) return
                if (attempt { installLock.withLock { add() } } == null) {
                    failed += label
                    return
                }
                changed = true
            }
            // Saved per item: closing the app halfway must not make a later removal look like a missing restore.
            if (seen.add(key)) saveSeen(seen)
        }

        val catalogs = mutableListOf<DesktopRepositoryCatalog>()
        for (repository in snapshot.repositories) {
            if (repository.type == ExternalExtensionType.IREADER) continue
            item("repo:${repository.type}:${repository.baseUrl}", repository.name.ifBlank { repository.baseUrl },
                savedUrl(repository) != null) { catalogs += host.fetchRepository(repository.baseUrl) }
        }

        val jsonIds = host.jsonSourceIds()
        val missingJson = snapshot.jsonSources.mapNotNull(::desktopJsonSource).filter { source ->
            val key = "json:${source.id}"
            if (source.id in jsonIds) { if (seen.add(key)) saveSeen(seen); false } else key !in seen
        }
        if (missingJson.isNotEmpty()) {
            if (attempt { host.addJsonSources(missingJson) } != null) {
                changed = true
                restoredSources += missingJson.map { it.id }
                seen += missingJson.map { "json:${it.id}" }
                saveSeen(seen)
            } else failed += missingJson.map { it.name }
        }

        var savedCatalogsRead = false
        for (extension in snapshot.extensions) {
            val kind = extension.kind.lowercase()
            if (kind !in SUPPORTED_KINDS) continue
            val key = "package:$kind:${extension.packageId}"
            if (extension.isDeleted) {
                // Removed on another device. What is installed here stays; a later reinstall there is new again.
                if (seen.remove(key)) saveSeen(seen)
                continue
            }
            item(key, extension.name, host.isInstalled(extension)) {
                val installed = payload(extension)?.let { bytes -> attempt { host.installPayload(extension, bytes) } }
                    ?: run {
                        // No usable copy in the cloud (packages over 5 MB travel without one): ask the repositories.
                        if (!savedCatalogsRead) {
                            savedCatalogsRead = true
                            val read = catalogs.mapTo(HashSet()) { it.repository.indexUrl }
                            for (url in host.repositoryUrls()) {
                                if (url !in read) attempt { host.fetchRepository(url) }?.let(catalogs::add)
                            }
                        }
                        val catalog = requireNotNull(catalogs.firstOrNull { catalog ->
                            catalog.extensions.any { it.packageName == extension.packageId }
                        }) { "No repository offers ${extension.packageId}" }
                        host.installFromRepository(catalog, extension.packageId)
                    }
                restoredSources += installed
            }
        }

        // The other devices' switches apply to what just arrived; sources already here keep this computer's switches.
        if (restoredSources.isNotEmpty()) {
            val json = snapshot.jsonSources.associate { it.id to it.isEnabled }
            val states = json + snapshot.sourceStates.associate { it.source to it.isEnabled }
            val (enabled, disabled) = restoredSources.filter { it in states }.partition { states.getValue(it) }
            if (enabled.isNotEmpty()) host.setSourcesEnabled(enabled, true)
            if (disabled.isNotEmpty()) host.setSourcesEnabled(disabled, false)
        }
        DesktopDriveRestoreResult(changed, failed.toList())
    }

    /** The cloud keeps the address without its index file, this host the index it resolved to. */
    private fun savedUrl(repository: SyncExtensionRepo): String? {
        val base = repository.baseUrl.trimEnd('/')
        return host.repositoryUrls().firstOrNull { it.trimEnd('/') == base || it.substringBeforeLast('/') == base }
    }

    private fun payload(extension: SyncExtensionPackage): ByteArray? {
        val encoded = extension.payloadBase64?.takeIf { extension.isPayloadIncluded && it.isNotBlank() } ?: return null
        val bytes = runCatching { Base64.getDecoder().decode(encoded) }.getOrNull() ?: return null
        return bytes.takeIf {
            it.isNotEmpty() && it.size <= MAX_SYNC_PACKAGE_SIZE_BYTES &&
                (extension.sizeBytes <= 0 || it.size.toLong() == extension.sizeBytes)
        }
    }

    private fun saveSeen(seen: Set<String>) {
        preferences.edit(SourcePreferenceEdit(changes = mapOf(SEEN_KEY to SourcePreferenceValue.TextSet(seen.toSet()))))
    }

    /** Null when [block] failed. A network timeout is a failure too, only the caller's own cancellation propagates. */
    private suspend fun <T : Any> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (_: CancellationException) {
        currentCoroutineContext().ensureActive()
        null
    } catch (_: Exception) {
        null
    } catch (_: LinkageError) {
        null
    }

    companion object {
        /** In `desktop_google_drive`; cleared when another account is connected. */
        const val SEEN_KEY = "seen_extensions"
        private val SUPPORTED_KINDS = setOf("mihon", "aniyomi", "tsundoku", "jar", "cloudstream")
    }
}

/** The stored desktop form of a synced JSON source, null when no desktop runtime serves it. */
internal fun desktopJsonSource(remote: SyncJsonSource): DesktopJsonSource? = when (remote.type) {
    JsonSourceType.TVBOX -> runCatching { TvBoxStoredConfig.parse(remote.config) }.getOrNull()
        ?.takeIf { MacCmsSourceRuntime.owns(remote.id) && it.api.isNotBlank() && !it.requiresSpider }
        ?.let { DesktopJsonSource(remote.id, remote.name, remote.config, remote.iconUrl, it.api) }
    JsonSourceType.LEGADO -> DesktopJsonSource(remote.id, remote.name, remote.config, remote.iconUrl)
        .takeIf { DesktopLegadoSourceRuntime.owns(it.id) }
        ?.let { stored -> DesktopLegadoCatalog.source(stored)?.let { stored.copy(api = it.config.bookSourceUrl) } }
    else -> null
}

/** The restore over the open session's registries and stores. */
internal class DesktopSessionDriveExtensions(private val session: DesktopSession) : DesktopDriveExtensionHost {
    override fun repositoryUrls() = session.repositories.saved().map { it.indexUrl }
    override suspend fun fetchRepository(address: String) = session.repositories.fetch(address)

    override fun isInstalled(extension: SyncExtensionPackage): Boolean {
        val ids = session.installedEntries().mapTo(HashSet()) { it.id }
        // A phone's JAR package id is its file name, which may carry a version this host's plugin id leaves out.
        return extension.packageId in ids || (extension.kind.equals("jar", ignoreCase = true) &&
            DesktopExtensionFiles.parserPluginId("${extension.packageId}.jar") in ids)
    }

    override suspend fun installPayload(extension: SyncExtensionPackage, bytes: ByteArray): List<String> {
        val file = Files.createTempFile("kototoro-drive-", ".tmp")
        try {
            Files.write(file, bytes)
            return session.installSynced(extension, file).sources.map { it.source.name }
        } finally { Files.deleteIfExists(file) }
    }

    override suspend fun installFromRepository(catalog: DesktopRepositoryCatalog, packageId: String): List<String> =
        session.installExtension(catalog, catalog.extensions.first { it.packageName == packageId })
            .sources.map { it.source.name }

    override fun jsonSourceIds() = session.jsonSourceList().mapTo(HashSet()) { it.id }

    override suspend fun addJsonSources(sources: List<DesktopJsonSource>) {
        check(session.jsonSources.add(sources)) { desktopText("jsonSources.saveFailed") }
        session.reloadJsonSources()
    }

    override fun setSourcesEnabled(names: Collection<String>, enabled: Boolean) = session.setSourcesEnabled(names, enabled)
}
