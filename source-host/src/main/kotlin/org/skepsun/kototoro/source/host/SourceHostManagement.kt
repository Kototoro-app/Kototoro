package org.skepsun.kototoro.source.host

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import org.skepsun.kototoro.core.source.*
import org.skepsun.kototoro.dex.ApkExtensionConverter
import org.skepsun.kototoro.dex.DexJarConverter
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipFile

@Serializable
internal data class HostManagementRequest(
    val managementVersion: Int, val operation: String, val path: String = "", val sha256: String = "",
    val packageName: String = "", val versionCode: Long = 0, val ecosystem: String = "",
    val playbackLeaseId: String? = null,
    val sourceIds: List<String> = emptyList(),
)
@Serializable
internal data class HostManagementResult(
    val managementVersion: Int = 1,
    val installed: List<HostInstalled> = emptyList(),
    val sourceTitles: Map<String, String> = emptyMap(),
    val activePluginOwners: Map<String, String> = emptyMap(),
    val discoverySourceIds: List<String> = emptyList(),
    val icon: String? = null,
    val playbackLeaseId: String? = null,
)
@Serializable
internal data class HostInstalled(val packageName: String, val versionCode: Long, val sha256: String, val ecosystem: String,
    val bundled: Boolean = false, val displayName: String = "", val versionName: String = "",
    val sourceNames: List<String> = emptyList(), val languages: List<String> = emptyList(), val isAdult: Boolean = false,
    /** Wire names of the sources this extension or plugin provides, so clients can manage them per extension. */
    val sourceIds: List<String> = emptyList())

/** App-owned immutable artifacts and atomic launch configuration; APK conversion runs on the embedding JVM. */
internal class SourceHostManagement(
    private val directory: Path,
    private val initial: SourceHostConfig,
    private val registry: MihonJarRegistry,
    private val pluginTitles: () -> Map<String, String> = { emptyMap() },
    private val pluginSources: () -> Map<SourceHostPluginKey, List<SourceRef>> = { emptyMap() },
    private val activePluginOwners: () -> Map<String, String> = { emptyMap() },
    private val retainAniyomi: (String) -> String? = { null },
    private val releaseAniyomi: (String) -> Boolean = { false },
    private val discoveryPreferences: SourcePreferenceStore? = null,
    private val installPlugins: (List<SourceHostPlugin>, beforePublish: () -> Unit) -> Unit,
) {
    private val json = Json { ignoreUnknownKeys = false; encodeDefaults = true }
    private val file = directory.resolve("installed.json")
    private var state = readInstalled(directory)
    private val seededPackages = initial.jars.map { it.identity.packageName }.toSet()
    /** Seeded plugins by [pluginKey]: the same ID may be a parser JAR in one ecosystem and a plugin in another. */
    private val seededPlugins = initial.plugins.map(::pluginKey).toSet()

    init {
        // No conversion runs before the first request: leftovers belong to a process that was stopped mid-install.
        removeArtifacts { name -> (name.startsWith(".convert-") && name.endsWith(".tmp")) ||
            (name.startsWith("conversion-") && name.endsWith(".jar")) }
    }

    @Synchronized
    fun exchange(request: String): String {
        val input = json.decodeFromString<HostManagementRequest>(request)
        require(input.managementVersion == 1) { "Unsupported management protocol" }
        if (input.operation == "publicDiscoverySources") {
            // Local catalogue IPC: only previously scored names are looked up; never return a mirror or run a parser.
            require(input.sourceIds.size <= 4096)
            val packages = registry.installed().flatMap { it.sources }.associateBy { it.source.name }
            val parsers = activePluginOwners()
            val valid = input.sourceIds.distinct().filter { name ->
                val descriptor = packages[name]
                if (descriptor != null) PublicDiscoveryAddress.extension(descriptor, discoveryPreferences)
                else name in parsers && PublicDiscoveryAddress.parser(name, discoveryPreferences)
            }
            return json.encodeToString(HostManagementResult(discoverySourceIds = valid))
        }
        if (input.operation == "icon") {
            val icon = (registry.icon(input.packageName) ?: pluginIcon(input.packageName))
                ?.let { java.util.Base64.getEncoder().encodeToString(it) }
            return json.encodeToString(HostManagementResult(icon = icon))
        }
        if (input.operation == "retainAniyomiPlaybackLease") {
            return json.encodeToString(HostManagementResult(
                playbackLeaseId = input.playbackLeaseId?.let(retainAniyomi),
            ))
        }
        if (input.operation == "releaseAniyomiPlaybackLease") {
            input.playbackLeaseId?.let(releaseAniyomi)
            return json.encodeToString(HostManagementResult())
        }
        when (input.operation) {
            "list" -> Unit
            "install" -> install(input)
            "uninstall" -> uninstall(input)
            else -> error("Unknown management operation")
        }
        if (input.operation != "list") pruneArtifacts()
        return json.encodeToString(HostManagementResult(installed = registry.installed().map {
            HostInstalled(it.metadata.packageName, it.metadata.versionCode, it.metadata.sha256, it.metadata.ecosystem.name,
                it.metadata.packageName in seededPackages, it.metadata.displayName, it.metadata.versionName,
                it.sources.map { source -> source.displayName }, it.sources.map { source -> source.source.locale }.distinct(),
                it.metadata.isNsfw, it.sources.map { source -> source.source.name })
        } + mergedPlugins(state).let { plugins ->
            val sources = pluginSources()
            val titles = pluginTitles()
            plugins.map {
                val key = pluginKey(it)
                val provided = sources[key].orEmpty()
                HostInstalled(it.id, it.versionCode, it.sha256.orEmpty(), key.ecosystem, key in seededPlugins,
                    it.displayName, it.versionName, sourceNames = provided.mapNotNull { source -> titles[source.name] },
                    languages = provided.map { source -> source.locale }.distinct(), isAdult = it.isAdult,
                    sourceIds = provided.map { source -> source.name })
            }
        },
            sourceTitles = pluginTitles() + registry.installed().flatMap { it.sources }.associate { it.source.name to it.displayName },
            activePluginOwners = activePluginOwners()))
    }

    private fun install(input: HostManagementRequest) {
        require(input.sha256.matches(Regex("[a-f0-9]{64}")))
        val archive = Path.of(input.path).toRealPath()
        require(archive.startsWith(directory.resolve("incoming").toRealPath()) && Files.isRegularFile(archive))
        require(hash(archive) == input.sha256) { "Downloaded artifact hash changed" }
        val artifacts = Files.createDirectories(directory.resolve("extensions"))
        val staging = Files.createTempFile(artifacts, "conversion-", ".jar")
        try {
            // Cloudstream plugins stay as published; their platform converts and rewrites them when it loads them.
            if (input.ecosystem == CloudstreamArtifacts.ECOSYSTEM ||
                (input.ecosystem.isEmpty() && CloudstreamArtifacts.isArchive(archive))
            ) {
                require(CloudstreamArtifacts.isArchive(archive)) { "Not a Cloudstream plugin (.cs3)" }
                require(input.packageName.matches(Regex("[A-Za-z0-9_.-]{1,200}")))
                val target = artifacts.resolve("${input.sha256}.cs3")
                Files.copy(archive, target, StandardCopyOption.REPLACE_EXISTING)
                val plugin = SourceHostPlugin(relativizeToDirectory(directory, target), input.packageName, input.sha256,
                    input.versionCode.coerceAtLeast(1L))
                val next = state.copy(plugins = state.plugins.filterNot { pluginKey(it) == pluginKey(plugin) } + plugin)
                installPlugins(mergedPlugins(next)) { persist(next) }
                state = next
                return
            }
            val report = if (ApkExtensionConverter.isApk(archive)) ApkExtensionConverter.convert(archive, staging).report
            else if (ZipFile(archive.toFile()).use { zip -> zip.entries().asSequence().any { it.name.matches(Regex("classes[0-9]*\\.dex")) } }) {
                DexJarConverter.convert(archive, staging)
            } else { Files.copy(archive, staging, StandardCopyOption.REPLACE_EXISTING); null }
            require(report?.brokenMethods.orEmpty().isEmpty()) { "Conversion produced broken methods" }
            val convertedHash = hash(staging)
            val target = artifacts.resolve("$convertedHash.jar")
            Files.move(staging, target, StandardCopyOption.REPLACE_EXISTING)
            val hasManifest = ZipFile(target.toFile()).use { it.getEntry("AndroidManifest.xml") != null }
            // IReader APKs carry no Tachiyomi keys; their `ireader` feature routes them before the Mihon inspector.
            val ireader = if (hasManifest) IReaderJarInspector.inspect(target) else null
            val requested = input.ecosystem.ifEmpty { if (hasManifest) "AUTO" else "JAR" }
            val ecosystem = if (requested == "AUTO" && ireader != null) IReaderJarInspector.ECOSYSTEM else requested
            require(ecosystem in setOf("AUTO", "MIHON", "ANIYOMI", "TSUNDOKU", "JAR", IReaderJarInspector.ECOSYSTEM))
            if (ecosystem == IReaderJarInspector.ECOSYSTEM) {
                val metadata = requireNotNull(ireader) { "Extension ecosystem mismatch" }
                require(metadata.isCompatible) {
                    "Incompatible lib version: ${metadata.libVersion} (supported: ${IReaderJarMetadata.LIB_VERSION_MIN}-${IReaderJarMetadata.LIB_VERSION_MAX})"
                }
                require(requested == "AUTO" || input.packageName.isEmpty() || input.packageName == metadata.packageName) {
                    "Extension ecosystem mismatch"
                }
                val plugin = SourceHostPlugin(relativizeToDirectory(directory, target), metadata.packageName, convertedHash,
                    metadata.versionCode, IReaderJarInspector.ECOSYSTEM, metadata.displayName, metadata.versionName,
                    metadata.isNsfw)
                val next = state.copy(plugins = state.plugins.filterNot { pluginKey(it) == pluginKey(plugin) } + plugin)
                installPlugins(mergedPlugins(next)) { persist(next) }
                state = next
            } else if (ecosystem == "JAR") {
                require(input.packageName.matches(Regex("[A-Za-z0-9_.-]{1,200}")))
                val versionCode = if (input.versionCode > 0L) input.versionCode else 1L
                val plugin = SourceHostPlugin(relativizeToDirectory(directory, target), input.packageName, convertedHash, versionCode)
                val next = state.copy(plugins = state.plugins.filterNot { pluginKey(it) == pluginKey(plugin) } + plugin)
                installPlugins(mergedPlugins(next)) { persist(next) }
                state = next
            } else {
                val metadata = MihonJarInspector().inspect(target)
                if (ecosystem != "AUTO") {
                    require(metadata.ecosystem.name == ecosystem) { "Extension ecosystem mismatch" }
                    require(input.packageName.matches(Regex("[A-Za-z0-9_.-]{1,200}")))
                }
                val packageName = if (ecosystem == "AUTO") metadata.packageName else input.packageName
                val versionCode = if (ecosystem == "AUTO") metadata.versionCode else input.versionCode
                val identity = MihonJarIdentity(packageName, versionCode, convertedHash)
                val next = state.copy(jars = state.jars.filterNot { it.identity.packageName == packageName } +
                    SourceHostJar(relativizeToDirectory(directory, target), identity))
                registry.replace(target, identity) { persist(next) }
                state = next
            }
        } finally {
            Files.deleteIfExists(staging)
        }
    }

    private fun uninstall(input: HostManagementRequest) {
        // Bundled preview artifacts cannot be removed through the managed-installation API.
        if (input.ecosystem == "JAR" || input.ecosystem == CloudstreamArtifacts.ECOSYSTEM || input.ecosystem == IReaderJarInspector.ECOSYSTEM) {
            // Only the plugin of the named ecosystem: another ecosystem's plugin with the same ID stays installed.
            val key = SourceHostPluginKey(input.ecosystem, input.packageName)
            require(key !in seededPlugins) { "Bundled parser cannot be removed" }
            val next = state.copy(plugins = state.plugins.filterNot { pluginKey(it) == key })
            installPlugins(mergedPlugins(next)) { persist(next) }; state = next
        } else {
            require(input.packageName !in seededPackages) { "Bundled extension cannot be removed" }
            val next = state.copy(jars = state.jars.filterNot { it.identity.packageName == input.packageName })
            persist(next); registry.unload(input.packageName); state = next
        }
    }

    /** The launcher icon dex-convert kept in a converted APK plugin (IReader); parser JARs have none. */
    private fun pluginIcon(id: String): ByteArray? {
        val plugin = mergedPlugins(state).firstOrNull { it.id == id && it.ecosystem != "JAR" } ?: return null
        return runCatching {
            ZipFile(plugin.path).use { zip ->
                val entry = zip.getEntry(org.skepsun.kototoro.dex.ApkIcon.ENTRY) ?: return@use null
                if (entry.size > 4 * 1024 * 1024) null else zip.getInputStream(entry).use { it.readNBytes(4 * 1024 * 1024) }
            }
        }.getOrNull()
    }

    /**
     * Converted artifacts are named by their hash, but DEX conversion is not byte-stable, so every reinstall of the
     * same plugin wrote another multi-megabyte copy. Keep only what the install record (or the seed) references.
     */
    private fun pruneArtifacts() {
        val referenced = (state.jars.map { it.path } + state.plugins.map { it.path } +
            initial.jars.map { it.path } + initial.plugins.map { it.path })
            .mapNotNull { resolveInstalledPath(directory, it).fileName?.toString() }.toSet()
        removeArtifacts { name ->
            (name.endsWith(".jar") || name.endsWith(".cs3")) && !name.startsWith("conversion-") && name !in referenced
        }
    }

    private fun removeArtifacts(stale: (String) -> Boolean) {
        val artifacts = directory.resolve("extensions")
        if (!Files.isDirectory(artifacts)) return
        val files = Files.list(artifacts).use { it.toList() }
        for (file in files) {
            if (!Files.isRegularFile(file) || !stale(file.fileName.toString())) continue
            // A retired runtime may still read an old artifact; where the OS refuses the delete, try next time.
            try { Files.deleteIfExists(file) } catch (_: java.io.IOException) {}
        }
    }

    private fun mergedPlugins(next: SourceHostConfig): List<SourceHostPlugin> {
        val resolvedNext = next.plugins.map { it.copy(path = resolveInstalledPath(directory, it.path).toString()) }
        return initial.plugins.filterNot { seed -> resolvedNext.any { pluginKey(it) == pluginKey(seed) } } + resolvedNext
    }

    private fun persist(next: SourceHostConfig) {
        val temp = Files.createTempFile(directory, "installed-", ".json")
        Files.writeString(temp, json.encodeToString(next))
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        /** See [SourceHostPluginKey]: installing or removing one plugin never touches another ecosystem's. */
        fun pluginKey(plugin: SourceHostPlugin): SourceHostPluginKey = SourceHostPluginKey.of(plugin)

        fun isManagement(request: String): Boolean =
            (runCatching { Json.parseToJsonElement(request) }.getOrNull() as? JsonObject)?.containsKey("managementVersion") == true

        fun resolveInstalledPath(directory: Path, rawPath: String): Path {
            val candidate = Path.of(rawPath)
            if (!candidate.isAbsolute) {
                return directory.resolve(candidate).normalize()
            }
            if (Files.isRegularFile(candidate)) {
                return candidate.normalize()
            }
            val fileName = candidate.fileName ?: return candidate.normalize()
            val relocated = directory.resolve("extensions").resolve(fileName).normalize()
            return if (Files.isRegularFile(relocated)) relocated else candidate.normalize()
        }

        fun relativizeToDirectory(directory: Path, target: Path): String {
            val normDir = directory.toAbsolutePath().normalize()
            val normTarget = target.toAbsolutePath().normalize()
            return if (normTarget.startsWith(normDir)) normDir.relativize(normTarget).toString() else normTarget.toString()
        }

        fun readInstalled(directory: Path): SourceHostConfig {
            val file = directory.resolve("installed.json")
            if (!Files.exists(file)) return SourceHostConfig(platformClass = "")
            val decoded = runCatching { Json.decodeFromString<SourceHostConfig>(Files.readString(file)) }
                .getOrElse { return SourceHostConfig(platformClass = "") }
            return decoded.copy(
                jars = decoded.jars.mapNotNull { jar ->
                    val resolved = resolveInstalledPath(directory, jar.path)
                    if (Files.isRegularFile(resolved)) jar.copy(path = relativizeToDirectory(directory, resolved)) else null
                },
                plugins = decoded.plugins.mapNotNull { plugin ->
                    val resolved = resolveInstalledPath(directory, plugin.path)
                    if (Files.isRegularFile(resolved)) plugin.copy(path = relativizeToDirectory(directory, resolved)) else null
                },
            )
        }

        fun hash(path: Path): String {
            val digest = MessageDigest.getInstance("SHA-256")
            Files.newInputStream(path).use { input ->
                val buffer = ByteArray(8192)
                while (true) { val size = input.read(buffer); if (size < 0) break; digest.update(buffer, 0, size) }
            }
            return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        }
    }
}
