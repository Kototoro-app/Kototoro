package org.skepsun.kototoro.source.ireader

import ireader.core.source.Dependencies
import kotlinx.coroutines.ThreadContextElement
import kotlinx.coroutines.withContext
import ireader.core.source.Source
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.skepsun.kototoro.core.source.SourcePreferenceStore
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.core.source.SourceUnavailableException
import org.skepsun.kototoro.source.host.IReaderJarInspector
import org.skepsun.kototoro.source.host.IReaderJarMetadata
import org.skepsun.kototoro.source.host.SourceHostPlugin
import org.skepsun.kototoro.source.host.SourceJarException
import org.skepsun.kototoro.source.host.SourceJarFailure
import java.io.Closeable
import java.lang.reflect.InvocationTargetException
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.security.MessageDigest
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** A source an IReader extension provides; [source] is the wire identity Android uses (`IREADER_<IReader id>`). */
data class IReaderSourceInfo(val source: SourceRef, val title: String, val pluginId: String, val language: String)

data class LoadedIReaderExtension(
    val plugin: SourceHostPlugin,
    val metadata: IReaderJarMetadata,
    val sources: List<IReaderSourceInfo>,
)

/**
 * Loads converted IReader extension JARs into their own class loaders, parent-first against the host's IReader
 * source-api, Ktor and OkHttp (an extension's JAR carries only its own classes), and constructs each declared source
 * with a [Dependencies] over the shared [clients].
 *
 * With a [catalogDirectory], each verified extension's source list is cached by SHA-256; a later [load] of the same
 * artifact registers the sources without running the extension, which is constructed on the first call (start-up
 * then costs no class loading in the interpreter-only iOS JVM). A replaced or unloaded extension keeps its class
 * loader open until the calls already running on it finish.
 */
class IReaderJarRegistry(
    private val clients: IReaderHttpClients,
    private val preferences: SourcePreferenceStore? = null,
    private val hostLoader: ClassLoader = IReaderJarRegistry::class.java.classLoader,
    private val catalogDirectory: Path? = null,
) : Closeable {
    private class Constructed(val loader: URLClassLoader, val sources: Map<String, Source>)

    private class Extension(val info: LoadedIReaderExtension, val path: Path, @Volatile var constructed: Constructed?) {
        var activeCalls = 0
        var retired = false

        fun closeIfIdle() {
            if (retired && activeCalls == 0) constructed?.loader?.close()
        }
    }

    private val extensions = LinkedHashMap<String, Extension>()
    private val stores = ConcurrentHashMap<String, IReaderPreferenceStore>()
    private var closed = false

    @Synchronized
    fun installed(): List<LoadedIReaderExtension> = extensions.values.map { it.info }

    @Synchronized
    fun sources(): List<IReaderSourceInfo> = extensions.values.flatMap { it.info.sources }

    @Synchronized
    fun owns(sourceName: String): Boolean = extensions.values.any { extension ->
        extension.info.sources.any { it.source.name == sourceName }
    }

    /** The persistent preference store of the source behind [sourceName], once its extension was constructed. */
    internal fun preferences(sourceName: String): IReaderPreferenceStore? = stores[sourceName]

    @Synchronized
    fun load(plugin: SourceHostPlugin): LoadedIReaderExtension = replace(plugin) {}

    /**
     * Builds and verifies [plugin] completely, runs [beforePublish] (the caller persists its record there), then
     * swaps it in; a failure anywhere leaves the previous version of the extension in place.
     */
    @Synchronized
    fun replace(plugin: SourceHostPlugin, beforePublish: () -> Unit): LoadedIReaderExtension {
        check(!closed) { "IReader registry is closed" }
        val path = Path.of(plugin.path)
        val catalogued = plugin.sha256?.let(::readCatalog)
        val metadata = IReaderJarInspector.inspect(path) ?: throw SourceJarException(SourceJarFailure.INVALID_MANIFEST)
        if (!metadata.isCompatible) {
            throw IllegalArgumentException(
                "Incompatible lib version: ${metadata.libVersion} (supported: ${IReaderJarMetadata.LIB_VERSION_MIN}-${IReaderJarMetadata.LIB_VERSION_MAX})",
            )
        }
        val (info, constructed) = if (catalogued != null && extensions[plugin.id] == null) {
            LoadedIReaderExtension(plugin, metadata, catalogued.map { it.info(plugin, metadata) }) to null
        } else {
            verify(path, plugin)
            val built = construct(path, metadata, plugin)
            val sources = built.sources.values.map { source -> describe(source, plugin, metadata) }
            plugin.sha256?.let { hash -> writeCatalog(hash, built.sources.values.map { CatalogEntry(it.id, it.name, it.lang) }) }
            LoadedIReaderExtension(plugin, metadata, sources) to built
        }
        try {
            beforePublish()
        } catch (failure: Throwable) {
            constructed?.loader?.close()
            throw failure
        }
        extensions.put(plugin.id, Extension(info, path, constructed))?.let { previous ->
            previous.info.sources.forEach { if (info.sources.none { next -> next.source.name == it.source.name }) stores.remove(it.source.name) }
            previous.retired = true
            previous.closeIfIdle()
        }
        return info
    }

    @Synchronized
    fun unload(id: String) {
        extensions.remove(id)?.let { extension ->
            extension.info.sources.forEach { stores.remove(it.source.name) }
            extension.retired = true
            extension.closeIfIdle()
        }
    }

    /** Runs [block] on the live source behind [sourceName], constructing its extension first if only catalogued. */
    suspend fun <T> withSource(sourceName: String, block: suspend (Source, IReaderSourceInfo) -> T): T {
        val (extension, info) = acquire(sourceName)
        try {
            val constructed = extension.constructed ?: synchronized(extension) {
                extension.constructed ?: run {
                    verify(extension.path, extension.info.plugin)
                    construct(extension.path, extension.info.metadata, extension.info.plugin).also { built ->
                        val names = built.sources.keys
                        if (extension.info.sources.any { it.source.name !in names }) {
                            built.loader.close()
                            throw SourceJarException(SourceJarFailure.INVALID_ARCHIVE)
                        }
                        extension.constructed = built
                    }
                }
            }
            val source = constructed.sources[sourceName] ?: throw SourceUnavailableException(sourceName)
            return try {
                withContext(ContextLoader(constructed.loader)) { block(source, info) }
            } catch (error: LinkageError) {
                // A class the extension expects from the host is missing or changed: fail the call, not the host.
                throw IllegalStateException("Incompatible IReader extension: $error", error)
            }
        } finally {
            synchronized(this) {
                extension.activeCalls--
                extension.closeIfIdle()
            }
        }
    }

    @Synchronized
    private fun acquire(sourceName: String): Pair<Extension, IReaderSourceInfo> {
        check(!closed) { "IReader registry is closed" }
        for (extension in extensions.values) {
            val info = extension.info.sources.firstOrNull { it.source.name == sourceName } ?: continue
            extension.activeCalls++
            return extension to info
        }
        throw SourceUnavailableException(sourceName)
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        extensions.values.forEach { it.retired = true; it.closeIfIdle() }
        extensions.clear()
        stores.clear()
    }

    private fun verify(path: Path, plugin: SourceHostPlugin) {
        val expected = plugin.sha256 ?: return
        if (!sha256(path).equals(expected, ignoreCase = true)) throw SourceJarException(SourceJarFailure.HASH_MISMATCH)
    }

    /** The extension's `source.class`, constructed like Android's loader: `(Dependencies)` first, then no arguments. */
    private fun construct(path: Path, metadata: IReaderJarMetadata, plugin: SourceHostPlugin): Constructed {
        val loader = IReaderClassLoader(path, hostLoader)
        try {
            val thread = Thread.currentThread()
            val previous = thread.contextClassLoader
            thread.contextClassLoader = loader
            val source = try {
                val type = Class.forName(metadata.sourceClass, true, loader)
                // A parent-owned class must never stand in for the extension's declared entry point.
                if (type.classLoader !== loader) throw SourceJarException(SourceJarFailure.INVALID_ARCHIVE)
                val withDependencies = type.constructors.firstOrNull { constructor ->
                    constructor.parameterTypes.size == 1 &&
                        constructor.parameterTypes[0].isAssignableFrom(Dependencies::class.java)
                }
                val store = withDependencies?.let { IReaderPreferenceStore(preferences?.open("ireader_${plugin.id}")) }
                val instance = if (withDependencies != null) {
                    withDependencies.newInstance(Dependencies(clients, requireNotNull(store)))
                } else type.getDeclaredConstructor().newInstance()
                val source = instance as? Source ?: throw SourceJarException(SourceJarFailure.INVALID_ARCHIVE)
                val wireName = sourceName(source.id)
                if (store != null) stores[wireName] = store
                return Constructed(loader, mapOf(wireName to source))
            } catch (error: InvocationTargetException) {
                val target = error.targetException ?: error
                throw if (target is LinkageError) SourceJarException(SourceJarFailure.INVALID_ARCHIVE, target) else target
            } catch (error: LinkageError) {
                throw SourceJarException(SourceJarFailure.INVALID_ARCHIVE, error)
            } finally {
                thread.contextClassLoader = previous
            }
        } catch (failure: Throwable) {
            loader.close()
            throw failure
        }
    }

    private fun describe(source: Source, plugin: SourceHostPlugin, metadata: IReaderJarMetadata) =
        CatalogEntry(source.id, source.name, source.lang).info(plugin, metadata)

    @Serializable
    private data class CatalogEntry(val id: Long, val name: String, val lang: String) {
        fun info(plugin: SourceHostPlugin, metadata: IReaderJarMetadata) = IReaderSourceInfo(
            SourceRef(sourceName(id), IReaderModelRules.locale(lang),
                if (metadata.isNsfw) "HENTAI_NOVEL" else "NOVEL"),
            name, plugin.id, lang,
        )
    }

    private fun readCatalog(sha256: String): List<CatalogEntry>? {
        val file = catalogDirectory?.resolve("$sha256.ireader.json") ?: return null
        if (!Files.isRegularFile(file)) return null
        return runCatching { CATALOG_JSON.decodeFromString(CATALOG, Files.readString(file)) }.getOrNull()
            ?.takeIf { it.isNotEmpty() }
    }

    private fun writeCatalog(sha256: String, entries: List<CatalogEntry>) {
        val directory = catalogDirectory ?: return
        runCatching {
            Files.createDirectories(directory)
            val temp = Files.createTempFile(directory, "ireader-", ".tmp")
            Files.writeString(temp, CATALOG_JSON.encodeToString(CATALOG, entries))
            Files.move(temp, directory.resolve("$sha256.ireader.json"), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** The extension's loader as the context class loader on whichever thread its coroutine resumes. */
    private class ContextLoader(private val loader: ClassLoader) :
        ThreadContextElement<ClassLoader?>, AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<ContextLoader>
        override fun updateThreadContext(context: CoroutineContext): ClassLoader? =
            Thread.currentThread().contextClassLoader.also { Thread.currentThread().contextClassLoader = loader }
        override fun restoreThreadContext(context: CoroutineContext, oldState: ClassLoader?) {
            Thread.currentThread().contextClassLoader = oldState
        }
    }

    companion object {
        const val SOURCE_PREFIX = "IREADER_"
        private val CATALOG_JSON = Json { ignoreUnknownKeys = true }
        private val CATALOG = ListSerializer(CatalogEntry.serializer())

        /** Android's `IReaderMangaSource.name`. */
        fun sourceName(ireaderId: Long) = "$SOURCE_PREFIX$ireaderId"

        internal fun sha256(path: Path): String {
            val digest = MessageDigest.getInstance("SHA-256")
            Files.newInputStream(path).use { input ->
                val buffer = ByteArray(8192)
                while (true) { val size = input.read(buffer); if (size < 0) break; digest.update(buffer, 0, size) }
            }
            return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        }
    }
}
