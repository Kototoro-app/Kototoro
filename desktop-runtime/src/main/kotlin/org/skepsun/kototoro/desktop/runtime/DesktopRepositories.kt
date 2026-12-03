package org.skepsun.kototoro.desktop.runtime

import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import org.skepsun.kototoro.core.source.*
import org.skepsun.kototoro.extensions.repo.*
import org.skepsun.kototoro.dex.ApkExtensionConverter
import org.skepsun.kototoro.dex.DexConversionException
import org.skepsun.kototoro.dex.DexConversionReport
import org.skepsun.kototoro.dex.DexJarConverter
import org.skepsun.kototoro.parserhost.ParserPluginException
import org.skepsun.kototoro.parserhost.ParserPluginFailure
import org.skepsun.kototoro.parserhost.ParserPluginInspector
import org.skepsun.kototoro.source.host.MihonJarInspector
import java.io.*
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

@Serializable
data class DesktopRepository(val indexUrl: String, val name: String, val signingKey: String)

/** The steps of a package install, in the order they happen; the window shows the latest one. */
enum class DesktopInstallPhase { DOWNLOADING, CONVERTING, INSTALLING }

/** Reports a stage with the bytes read so far and the declared total (-1 when it is unknown). */
typealias DesktopInstallProgress = (DesktopInstallPhase, Long, Long) -> Unit

data class DesktopRepositoryCatalog(
    val repository: DesktopRepository,
    val extensions: List<ExtensionStoreIndex.Extension>,
    private val parserPluginPackages: Set<String> = emptySet(),
    private val cloudstreamPluginPackages: Set<String> = emptySet(),
) {
    /** The same catalog under a user-chosen repository name; the private package sets do not survive a plain copy. */
    fun renamed(name: String) = DesktopRepositoryCatalog(
        repository.copy(name = name), extensions, parserPluginPackages, cloudstreamPluginPackages,
    )

    fun isParserPlugin(extension: ExtensionStoreIndex.Extension): Boolean =
        extension.packageName in parserPluginPackages

    /** A Cloudstream `.cs3` (its `apkUrl`); its package name is the plugin's internal name. */
    fun isCloudstreamPlugin(extension: ExtensionStoreIndex.Extension): Boolean =
        extension.packageName in cloudstreamPluginPackages
}
data class DesktopManagedJar(val path: Path, val identity: MihonJarIdentity)

/** Repository metadata and immutable app-owned artifacts; construction/execution remains in source-host. */
class DesktopRepositories(
    root: Path,
    private val preferences: SourcePreferences,
    /**
     * Android's GitHub download mirror, applied to the artifacts and Cloudstream lists a repository points at. The
     * repository's own index address is never rewritten: it is what the user typed, what gets saved, and what relative
     * package URLs resolve against.
     */
    private val mirror: (String) -> String = { it },
) : Closeable {
    private val http = DesktopRepositoryHttp()
    private val artifacts = root.toAbsolutePath().normalize().resolve("extensions")
    private val inspector = MihonJarInspector()
    private val parserInspector = ParserPluginInspector()
    val errors = mutableListOf<String>()
    /**
     * Guards every read-modify-write of the saved list. A refresh writes its result after an arbitrary network wait,
     * so a deletion that lands in between must not be undone by the refresh (see [storeRefreshed]).
     */
    private val repositoryLock = Any()
    @Volatile
    private var repositories = try {
        val encoded = (preferences.snapshot()["repositories"] as? SourcePreferenceValue.Text)?.value
        if (encoded == null) emptyList() else SourceProtocolJson.decodeFromString<List<DesktopRepository>>(encoded).also {
            require(it.map { repository -> repository.indexUrl }.distinct().size == it.size)
            it.forEach { repository -> repositoryUri(repository.indexUrl) }
        }
    } catch (error: Exception) {
        errors += DesktopRuntimeStrings.text("runtime.repository.recordReadFailed", "could not read the saved repositories: %s", error.message ?: "")
        emptyList()
    }

    fun saved(): List<DesktopRepository> = repositories.toList()

    /**
     * Gives a saved repository the name the user typed. The index address stays the identity: it is what a
     * refresh resolves against, and renaming must not drop the repository from the saved list.
     */
    fun rename(indexUrl: String, name: String): Boolean = synchronized(repositoryLock) {
        val trimmed = name.trim()
        val current = repositories.firstOrNull { it.indexUrl == indexUrl }
        when {
            trimmed.isEmpty() || current == null -> false
            current.name == trimmed -> true
            else -> {
                val updated = repositories.map { if (it.indexUrl == indexUrl) it.copy(name = trimmed) else it }
                persistRepositoryPreference(preferences, "repositories",
                    SourcePreferenceValue.Text(SourceProtocolJson.encodeToString(updated)))
                repositories = updated
                true
            }
        }
    }

    /**
     * Forgets a saved repository. Installed extensions stay installed (Android keeps them too and only marks
     * them as not coming from a known repository), and no artifact is deleted here; this only drops the index
     * entry so the repository stops appearing in the list. False means the address was not saved.
     */
    fun remove(indexUrl: String): Boolean = synchronized(repositoryLock) {
        val remaining = repositories.filterNot { it.indexUrl == indexUrl }
        if (remaining.size == repositories.size) {
            false
        } else {
            persistRepositoryPreference(preferences, "repositories",
                SourcePreferenceValue.Text(SourceProtocolJson.encodeToString(remaining)))
            repositories = remaining
            true
        }
    }

    /**
     * [savedBefore] is the saved list a refresh started from. A repository in it that is gone when the response is
     * written was deleted while the refresh ran, and the refresh must not recreate it; an address outside the
     * snapshot is a new repository and is stored normally. A refreshing caller that already took its own list
     * (`checkUpdates`, the catalog chips) passes it, so a deletion that lands before the fetch starts is caught too.
     * The default is the list at call time.
     */
    suspend fun fetch(
        address: String,
        savedBefore: Set<String> = repositories.mapTo(HashSet()) { it.indexUrl },
    ): DesktopRepositoryCatalog = withContext(Dispatchers.IO) {
        val input = repositoryUri(address)
        val name = input.path.substringAfterLast('/').lowercase()
        // Cloudstream repositories: a repo.json naming plugin lists, or a plugin list itself.
        if (name == "repo.json" || name == "plugins.json") {
            fetchCloudstream(address, savedBefore)?.let { return@withContext it }
        } else if (input.host == "raw.githubusercontent.com" && name.endsWith(".json")) {
            // Mihon indexes live on the same host; when the probe fails they are read as before.
            try { fetchCloudstream(address, savedBefore)?.let { return@withContext it } }
            catch (error: CancellationException) { throw error }
            catch (_: Exception) { }
        }
        val candidates = when {
            name.endsWith(".pb") || name.endsWith(".json") && name != "repo.json" -> listOf(input)
            else -> {
                require(input.query == null) { DesktopRuntimeStrings.text("runtime.repository.fullIndex", "a repository URL with a query must point at a full index.pb, index.json or index.min.json") }
                val base = if (name == "repo.json") input.resolve(".") else {
                    URI(input.toString().trimEnd('/') + "/")
                }
                // Modern indexes first; Aniyomi and older repositories only publish the legacy array.
                listOf(base.resolve("index.pb"), base.resolve("index.json"), base.resolve("index.min.json"))
            }
        }
        var last: Exception? = null
        for (url in candidates) {
            try { return@withContext fetchIndex(url, savedBefore) }
            catch (error: RepositoryHttpException) {
                if (error.status != 404) throw error
                last = error
            }
        }
        throw requireNotNull(last)
    }

    private suspend fun fetchIndex(uri: URI, savedBefore: Set<String>): DesktopRepositoryCatalog {
        val (actual, bytes) = bytes(uri)
        val legacy = !uri.path.endsWith(".pb", ignoreCase = true) && bytes.decodeToString().trimStart().startsWith("[")
        val index = if (legacy) decodeLegacyExtensionIndex(bytes, legacyRepositoryName(actual))
            else decodeExtensionStoreIndex(bytes, uri.path.endsWith(".pb", ignoreCase = true))
        require(index.name.isNotBlank()) { DesktopRuntimeStrings.text("runtime.repository.emptyName", "the repository has no name") }
        val previous = repositories.firstOrNull { it.indexUrl == actual.toString() }
        require(previous == null || previous.signingKey == index.signingKey) { DesktopRuntimeStrings.text("runtime.repository.signingChanged", "the repository's signing information changed; check the address") }
        val external = index.extensionListUrl?.takeIf(String::isNotBlank)
        val inline = index.extensionList
        val (resourceBase, rows) = if (inline != null) actual to inline.extensions else {
            val target = repositoryUri(actual.resolve(requireNotNull(external) { DesktopRuntimeStrings.text("runtime.repository.noExtensions", "the repository has no extension list") }).toString())
            val (listActual, data) = bytes(target)
            listActual to decodeExtensionStoreList(data, target.path.endsWith(".pb", ignoreCase = true)).extensions
        }
        require(rows.size <= 20_000 && rows.map { it.packageName }.distinct().size == rows.size) { DesktopRuntimeStrings.text("runtime.repository.invalidExtensions", "the repository's extension list is invalid") }
        val parserPluginPackages = if (legacy) rows.filter(::isLegacyParserPlugin).mapTo(linkedSetOf()) {
            it.packageName
        } else emptySet()
        val extensions = rows.map { row ->
            require(row.packageName.matches(Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")) && row.versionCode > 0) {
                DesktopRuntimeStrings.text("runtime.repository.invalidIdentity", "the repository extension's identity is invalid")
            }
            fun resolved(address: String) = address.takeIf(String::isNotBlank)?.let {
                repositoryUri(resourceBase.resolve(it).toString()).toString()
            }.orEmpty()
            row.copy(resources = row.resources.copy(jarUrl = resolved(row.resources.jarUrl), apkUrl = resolved(row.resources.apkUrl)))
        }
        // A refresh must not undo a rename: the stored name wins, the index header only names a new record.
        val savedName = repositories.firstOrNull { it.indexUrl == actual.toString() }?.name ?: index.name
        val repository = DesktopRepository(actual.toString(), savedName, index.signingKey)
        storeRefreshed(repository, savedBefore)
        return DesktopRepositoryCatalog(repository, extensions, parserPluginPackages)
    }

    /**
     * A Cloudstream repository (`{"name", "pluginLists": [...]}`) or plugin list (`[{"internalName", "url", ...}]`)
     * as an extension catalog: one entry per `.cs3`, versioned by the plugin version. Null for any other document.
     */
    private suspend fun fetchCloudstream(address: String, savedBefore: Set<String>): DesktopRepositoryCatalog? {
        val (_, bytes) = try { bytes(mirrored(cloudstreamMirror(address))) } catch (error: RepositoryHttpException) {
            if (error.status == 404) return null else throw error
        }
        val document = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(bytes.decodeToString()) }.getOrNull()
            ?: return null
        val (name, lists) = when (document) {
            is kotlinx.serialization.json.JsonObject -> {
                val lists = (document["pluginLists"] as? kotlinx.serialization.json.JsonArray) ?: return null
                (document.text("name") ?: DesktopRuntimeStrings.text("runtime.repository.cloudstreamDefault", "Cloudstream repository")) to lists.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
            }
            is kotlinx.serialization.json.JsonArray -> {
                if ((document.firstOrNull() as? kotlinx.serialization.json.JsonObject)?.text("internalName") == null) return null
                DesktopRuntimeStrings.text("runtime.repository.cloudstreamPlugins", "Cloudstream plugin list") to listOf(address)
            }
            else -> return null
        }
        val plugins = lists.flatMap { list ->
            val (listActual, data) = bytes(mirrored(cloudstreamMirror(list)))
            (kotlinx.serialization.json.Json.parseToJsonElement(data.decodeToString()) as? kotlinx.serialization.json.JsonArray)
                .orEmpty().mapNotNull { it as? kotlinx.serialization.json.JsonObject }.mapNotNull { plugin ->
                    val id = plugin.text("internalName") ?: return@mapNotNull null
                    val url = plugin.text("url") ?: return@mapNotNull null
                    // Status 0 marks a plugin its authors took down.
                    if (plugin.text("status") == "0") return@mapNotNull null
                    val version = plugin.text("version")?.toLongOrNull()?.coerceAtLeast(1) ?: 1
                    ExtensionStoreIndex.Extension(
                        name = plugin.text("name") ?: id,
                        packageName = DesktopExtensionFiles.cloudstreamPluginId(id),
                        resources = ExtensionStoreIndex.Resources(
                            apkUrl = listActual.resolve(url).toString(),
                            iconUrl = plugin.text("iconUrl").orEmpty(),
                        ),
                        extensionLib = "cloudstream",
                        versionCode = version,
                        versionName = "v$version",
                        contentWarning = ExtensionStoreIndex.ContentWarning.UNSPECIFIED,
                        sources = listOf(ExtensionStoreIndex.Source(0, plugin.text("name") ?: id,
                            plugin.text("language").orEmpty())),
                    )
                }
        }.distinctBy { it.packageName }
        require(plugins.isNotEmpty()) { DesktopRuntimeStrings.text("runtime.repository.cloudstreamEmpty", "the Cloudstream repository has no usable plugins") }
        // Same rule as the Mihon index: a stored name survives a refresh.
        val savedName = repositories.firstOrNull { it.indexUrl == address }?.name ?: name
        val repository = DesktopRepository(address, savedName, CLOUDSTREAM_SIGNING_KEY)
        storeRefreshed(repository, savedBefore)
        return DesktopRepositoryCatalog(repository, plugins, cloudstreamPluginPackages = plugins.mapTo(linkedSetOf()) { it.packageName })
    }

    /**
     * Saves a refreshed repository unless it was deleted while the refresh was reading. Android checks the stored row
     * before every refresh write for the same reason; the snapshot taken when the read started is the desktop
     * equivalent of that row, and the lock makes the check and the write atomic with [remove].
     */
    private fun storeRefreshed(repository: DesktopRepository, savedBefore: Set<String>): Boolean =
        synchronized(repositoryLock) {
            if (repository.indexUrl in savedBefore && repositories.none { it.indexUrl == repository.indexUrl }) {
                // Deleted mid-refresh: keep the deletion, and let the caller finish with the catalog it already read.
                false
            } else {
                val updated = repositories.filterNot { it.indexUrl == repository.indexUrl } + repository
                persistRepositoryPreference(preferences, "repositories", SourcePreferenceValue.Text(SourceProtocolJson.encodeToString(updated)))
                repositories = updated
                true
            }
        }

    private fun kotlinx.serialization.json.JsonObject.text(key: String): String? =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotBlank() && it != "null" }

    /** The legacy array has no header: name it after where it lives (owner/repository on GitHub-style hosts). */
    private fun legacyRepositoryName(uri: URI): String {
        val parts = uri.path.split('/').filter(String::isNotBlank).dropLast(1)
        // raw hosts: /owner/name/branch/…; jsDelivr: /gh/owner/name@branch/…
        val tail = parts.dropWhile { it == "gh" }.take(2).map { it.substringBefore('@') }
        return (listOf(uri.host.orEmpty()) + tail).filter(String::isNotBlank).joinToString("/").ifBlank { DesktopRuntimeStrings.text("runtime.repository.defaultName", "Extension repository") }
    }

    private suspend fun bytes(uri: URI): Pair<URI, ByteArray> = http.read(uri, INDEX_LIMIT) { actual, input ->
        val output = ByteArrayOutputStream()
        copy(input, output)
        actual to output.toByteArray()
    }

    /** A download address through the user's GitHub mirror; the direct connection leaves it untouched. */
    private fun mirrored(url: String): URI = repositoryUri(mirror(url))

    suspend fun download(
        catalog: DesktopRepositoryCatalog,
        extension: ExtensionStoreIndex.Extension,
        progress: DesktopInstallProgress? = null,
    ): DesktopManagedJar {
        require(catalog.repository in repositories && extension in catalog.extensions) { DesktopRuntimeStrings.text("runtime.extension.refreshFirst", "refresh the repositories first") }
        require(!catalog.isParserPlugin(extension)) { DesktopRuntimeStrings.text("runtime.extension.parserInstall", "parser plugins must be installed with the parser flow") }
        // Prefer the repository's own JVM jar; an APK-only entry is downloaded and converted locally.
        val address = extension.resources.jarUrl.ifBlank { extension.resources.apkUrl }
        require(address.isNotBlank()) { DesktopRuntimeStrings.text("runtime.extension.noDownload", "this extension has no downloadable package") }
        return stagedDownload(mirrored(address), JAR_LIMIT, progress) { temporary -> stageFile(temporary, extension, progress) }
    }

    suspend fun downloadParserPlugin(
        catalog: DesktopRepositoryCatalog,
        extension: ExtensionStoreIndex.Extension,
        progress: DesktopInstallProgress? = null,
    ): DesktopManagedParserPlugin {
        require(catalog.repository in repositories && extension in catalog.extensions) { DesktopRuntimeStrings.text("runtime.extension.refreshFirst", "refresh the repositories first") }
        require(catalog.isParserPlugin(extension)) { DesktopRuntimeStrings.text("runtime.extension.notParser", "the repository item is not a parser plugin") }
        val address = extension.resources.jarUrl.ifBlank { extension.resources.apkUrl }
        require(address.isNotBlank()) { DesktopRuntimeStrings.text("runtime.extension.parserNoDownload", "this parser plugin has no downloadable package") }
        return stagedDownload(mirrored(address), JAR_LIMIT, progress) { temporary ->
            stageParserFile(temporary, extension.packageName, progress)
        }.copy(versionCode = extension.versionCode)
    }

    suspend fun import(path: Path): DesktopManagedJar = withContext(Dispatchers.IO) {
        Files.newInputStream(path).use { stage(it, null) }
    }

    /**
     * The launcher icon an installed extension APK shipped ([DesktopExtensionIcons]); null for a jar built without
     * resources, which is what a Keiyoushi-style jar is.
     */
    fun packagedIcon(sha256: String): Path? =
        DesktopExtensionIcons.pathOf(artifacts.resolve("$sha256.jar")).takeIf { Files.isRegularFile(it) }

    /** A Cloudstream `.cs3`, kept as published (its DEX is converted when loaded); [id] defaults to the file name. */
    suspend fun importCloudstreamPlugin(path: Path, id: String = DesktopExtensionFiles.cloudstreamPluginId(path.fileName.toString())):
        DesktopManagedCloudstreamPlugin = withContext(Dispatchers.IO) {
        Files.newInputStream(path).use { stageCloudstreamPlugin(it, id) }
    }

    /** Downloads a Cloudstream plugin from its repository URL (GitHub raw links are served through jsDelivr). */
    suspend fun downloadCloudstreamPlugin(
        url: String,
        id: String,
        progress: DesktopInstallProgress? = null,
    ): DesktopManagedCloudstreamPlugin =
        stagedDownload(mirrored(cloudstreamMirror(url)), JAR_LIMIT, progress) { temporary ->
            stageCloudstreamFile(temporary, id, progress)
        }

    private suspend fun stageCloudstreamPlugin(input: InputStream, id: String): DesktopManagedCloudstreamPlugin =
        staged(input) { temporary -> stageCloudstreamFile(temporary, id, null) }

    private fun stageCloudstreamFile(temporary: Path, id: String, progress: DesktopInstallProgress?): DesktopManagedCloudstreamPlugin {
        require(DesktopExtensionFiles.isCloudstreamPlugin(temporary)) { DesktopRuntimeStrings.text("runtime.extension.invalidCloudstream", "not a valid Cloudstream plugin (.cs3)") }
        progress?.invoke(DesktopInstallPhase.INSTALLING, 0, -1)
        val sha256 = java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(temporary))
            .joinToString("") { "%02x".format(it) }
        return DesktopManagedCloudstreamPlugin(publish(temporary, sha256, "cs3"), id, sha256)
    }

    /**
     * A kototoro / kotatsu / Tsuki plugin jar: no Android manifest, identified by its factory entry point. The jars
     * Android repositories publish hold only `classes.dex`; those are converted to class files first, and the managed
     * artifact (what is hashed, stored and restored) is always the converted JVM jar.
     */
    suspend fun importParserPlugin(path: Path): DesktopManagedParserPlugin = withContext(Dispatchers.IO) {
        Files.newInputStream(path).use { input ->
            stageParserPlugin(input, DesktopExtensionFiles.parserPluginId(path.fileName.toString()))
        }
    }

    private suspend fun stageParserPlugin(input: InputStream, id: String): DesktopManagedParserPlugin =
        staged(input) { temporary -> stageParserFile(temporary, id, null) }

    private suspend fun stageParserFile(
        temporary: Path,
        id: String,
        progress: DesktopInstallProgress?,
    ): DesktopManagedParserPlugin {
        var conversion: DexConversionReport? = null
        val converted = Files.createTempFile(artifacts, ".converted-", ".tmp")
        try {
            val ready = try {
                parserInspector.inspect(temporary)
                temporary
            } catch (error: ParserPluginException) {
                if (error.failure != ParserPluginFailure.DEX_ONLY) throw error
                progress?.invoke(DesktopInstallPhase.CONVERTING, 0, -1)
                conversion = try {
                    DexJarConverter.convert(temporary, converted)
                } catch (failure: DexConversionException) {
                    throw IOException(DesktopRuntimeStrings.text("runtime.extension.dexConvertFailed", "could not convert the Android DEX plugin to JVM class files: %s", failure.failure), failure)
                }
                converted
            }
            val metadata = parserInspector.inspect(ready)
            progress?.invoke(DesktopInstallPhase.INSTALLING, 0, -1)
            val target = publish(ready, metadata.sha256)
            parserInspector.verify(parserInspector.inspect(target), metadata.sha256)
            return DesktopManagedParserPlugin(target, id, metadata.sha256, conversion)
        } finally { Files.deleteIfExists(converted) }
    }

    /**
     * A Keiyoushi-style JAR, or an Android APK that is first converted to the same shape (class files and a text
     * manifest decoded from the binary one). The managed artifact is always the JVM jar.
     */
    private suspend fun stage(input: InputStream, expected: ExtensionStoreIndex.Extension?): DesktopManagedJar =
        staged(input) { temporary -> stageFile(temporary, expected, null) }

    private suspend fun stageFile(
        temporary: Path,
        expected: ExtensionStoreIndex.Extension?,
        progress: DesktopInstallProgress?,
    ): DesktopManagedJar {
        val converted = Files.createTempFile(artifacts, ".converted-", ".tmp")
        try {
            val apk = ApkExtensionConverter.isApk(temporary)
            val ready = if (apk) {
                progress?.invoke(DesktopInstallPhase.CONVERTING, 0, -1)
                try { ApkExtensionConverter.convert(temporary, converted) } catch (failure: DexConversionException) {
                    throw IOException(DesktopRuntimeStrings.text("runtime.extension.apkConvertFailed", "could not convert the Android APK to JVM class files: %s", failure.failure), failure)
                }
                converted
            } else temporary
            val metadata = inspector.inspect(ready)
            require(expected == null || metadata.packageName == expected.packageName &&
                metadata.versionCode == expected.versionCode && metadata.extensionLib == expected.extensionLib) {
                DesktopRuntimeStrings.text("runtime.extension.mismatch", "the downloaded extension's package, version or API does not match the repository")
            }
            val identity = MihonJarIdentity(metadata.packageName, metadata.versionCode, metadata.sha256)
            progress?.invoke(DesktopInstallPhase.INSTALLING, 0, -1)
            val target = publish(ready, metadata.sha256)
            inspector.verify(inspector.inspect(target), identity)
            // Android shows the source with the launcher icon of its APK; the conversion drops the resources.
            if (apk) DesktopExtensionIcons.store(temporary, target)
            return DesktopManagedJar(target, identity)
        } finally { Files.deleteIfExists(converted) }
    }

    /**
     * Downloads [uri] into an app-owned temporary file, then stages it. The HTTP layer's deadline covers the download
     * only; APK/dex conversion, inspection and publishing run after it, so a slow conversion cannot time out the read.
     * A cancelled install leaves no partial file: the temporary is removed on every path out of here.
     */
    private suspend fun <T> stagedDownload(
        uri: URI,
        limit: Long,
        progress: DesktopInstallProgress?,
        stage: suspend (Path) -> T,
    ): T {
        Files.createDirectories(artifacts)
        require(Files.isDirectory(artifacts, LinkOption.NOFOLLOW_LINKS)) { DesktopRuntimeStrings.text("runtime.extension.notDirectory", "the extension directory must be a real directory") }
        val temporary = Files.createTempFile(artifacts, ".download-", ".tmp")
        try {
            progress?.invoke(DesktopInstallPhase.DOWNLOADING, 0, -1)
            http.download(uri, limit, temporary, onProgress = { read, total ->
                progress?.invoke(DesktopInstallPhase.DOWNLOADING, read, total)
            }) { _, _ -> }
            currentCoroutineContext().ensureActive()
            return stage(temporary)
        } finally { Files.deleteIfExists(temporary) }
    }

    /** Copies [input] into an app-owned temporary file within the size limit; [inspect] publishes or throws. */
    private suspend fun <T> staged(input: InputStream, inspect: suspend (Path) -> T): T {
        Files.createDirectories(artifacts)
        require(Files.isDirectory(artifacts, LinkOption.NOFOLLOW_LINKS)) { DesktopRuntimeStrings.text("runtime.extension.notDirectory", "the extension directory must be a real directory") }
        val temporary = Files.createTempFile(artifacts, ".download-", ".tmp")
        try {
            Files.newOutputStream(temporary).use { output -> copy(input, output, JAR_LIMIT) }
            currentCoroutineContext().ensureActive()
            return inspect(temporary)
        } finally { Files.deleteIfExists(temporary) }
    }

    /** Artifacts are immutable and named by their SHA-256, so the same bytes are stored once. */
    private fun publish(temporary: Path, sha256: String, extension: String = "jar"): Path {
        val target = artifacts.resolve("$sha256.$extension")
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) Files.move(temporary, target)
        require(Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) { DesktopRuntimeStrings.text("runtime.extension.notRegularFile", "the extension file must be a regular file") }
        return target
    }

    private suspend fun copy(input: InputStream, output: OutputStream, limit: Long = INDEX_LIMIT) {
        val buffer = ByteArray(65536)
        var copied = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            copied += count
            require(copied <= limit) { DesktopRuntimeStrings.text("runtime.repository.tooLarge", "the repository data exceeds the size limit") }
            output.write(buffer, 0, count)
        }
    }

    /**
     * Deletes managed artifacts no install record refers to (uninstalled or superseded versions). A file still held
     * open by a retiring class loader cannot be deleted on Windows; it is left for the next cleanup.
     */
    fun cleanupArtifacts(referenced: Set<Path>): Int {
        if (!Files.isDirectory(artifacts, LinkOption.NOFOLLOW_LINKS)) return 0
        val keep = referenced.map { it.toAbsolutePath().normalize() }.toSet()
        var removed = 0
        Files.list(artifacts).use { files ->
            for (file in files.toList()) {
                val name = file.fileName.toString()
                if (!(name.endsWith(".jar") || name.endsWith(".cs3")) || name.startsWith(".") ||
                    file.toAbsolutePath().normalize() in keep) continue
                if (runCatching { Files.deleteIfExists(file) }.getOrDefault(false)) removed++
            }
        }
        return removed
    }

    override fun close() = http.close()

    companion object {
        private fun isLegacyParserPlugin(extension: ExtensionStoreIndex.Extension): Boolean =
            extension.sources.isEmpty() && extension.resources.jarUrl.isBlank() &&
                runCatching { URI(extension.resources.apkUrl).path }.getOrNull()
                    ?.endsWith(".jar", ignoreCase = true) == true

        /**
         * Cloudstream repositories link `raw.githubusercontent.com`, which is often unreachable; jsDelivr serves the
         * same files (`/gh/<owner>/<repo>@<branch>/<path>`). Other URLs are used as given.
         */
        fun cloudstreamMirror(url: String): String {
            val match = Regex("^https://raw\\.githubusercontent\\.com/([^/]+)/([^/]+)/([^/]+)/(.+)$").find(url) ?: return url
            val (owner, repo, branch, path) = match.destructured
            return "https://cdn.jsdelivr.net/gh/$owner/$repo@$branch/$path"
        }

        /** Cloudstream repositories are unsigned; recorded so a later read of the same address is not taken for one. */
        const val CLOUDSTREAM_SIGNING_KEY = "cloudstream"
        private const val INDEX_LIMIT = 16L * 1024 * 1024
        private const val JAR_LIMIT = 64L * 1024 * 1024
    }
}

/** The existing preference backend publishes memory even on failed writes; restore its prior snapshot on failure. */
fun persistRepositoryPreference(preferences: SourcePreferences, key: String, value: SourcePreferenceValue) {
    val previous = preferences.snapshot()[key]
    if (!preferences.edit(SourcePreferenceEdit(changes = mapOf(key to value)))) {
        preferences.edit(SourcePreferenceEdit(changes = mapOf(key to previous)))
        throw IOException(DesktopRuntimeStrings.text("runtime.extension.recordSaveFailed", "could not save the repository or extension record; nothing was installed"))
    }
}
