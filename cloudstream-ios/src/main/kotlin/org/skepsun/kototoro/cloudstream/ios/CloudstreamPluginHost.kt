package org.skepsun.kototoro.cloudstream.ios

import com.lagradost.cloudstream3.USER_AGENT
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import org.skepsun.kototoro.cloudstream.desktop.CloudstreamPluginRegistry
import org.skepsun.kototoro.cloudstream.desktop.CloudstreamSourceRuntime
import org.skepsun.kototoro.core.source.RoutedSourceRuntime
import org.skepsun.kototoro.core.source.SourceBrowserSession
import org.skepsun.kototoro.core.source.SourceChapter
import org.skepsun.kototoro.core.source.SourceContent
import org.skepsun.kototoro.core.source.SourceDetailsFetchMode
import org.skepsun.kototoro.core.source.SourceFilter
import org.skepsun.kototoro.core.source.SourceInvalidArgumentException
import org.skepsun.kototoro.core.source.SourceOperationUnsupportedException
import org.skepsun.kototoro.core.source.SourcePage
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.core.source.SourceRuntime
import org.skepsun.kototoro.core.source.SourceUnavailableException
import org.skepsun.kototoro.source.host.SourceHostPlugin
import org.skepsun.kototoro.source.host.SourceImageStore
import java.io.Closeable
import java.nio.file.Files
import java.nio.file.Path

/**
 * Cloudstream `.cs3` plugins of one embedded-JVM session: the installed plugin set ([SourceHostPlugin]s whose
 * artifact is a `.cs3`) kept loaded in one [CloudstreamPluginRegistry], served through one route.
 *
 * Cloudstream's provider list and HTTP client are process-wide globals, so the registry lives as long as the platform
 * and is shared by every runtime set the host opens; it is created when the first plugin loads, so a session without
 * Cloudstream plugins never initializes the library. Plugins convert (DEX to class files) when they first load and
 * the result is cached by content hash under [cache].
 */
class CloudstreamPluginHost(
    private val cache: Path,
    private val context: Any?,
    private val client: OkHttpClient,
    private val images: SourceImageStore?,
    /** The platform's record of the challenge last seen on a site (its URL and User-Agent), if any. */
    private val challengeSession: (String) -> SourceBrowserSession? = { null },
) : Closeable {
    @Volatile private var registry: CloudstreamPluginRegistry? = null
    @Volatile private var runtime: CloudstreamSourceRuntime? = null

    /** Owns the loaded plugins' sources only; lists nothing until a plugin loaded. */
    val route = RoutedSourceRuntime.Route(::owns, Delegate())

    fun owns(sourceName: String): Boolean = registry?.owns(sourceName) == true

    /** Wire name → provider name, for host management replies. */
    fun titles(): Map<String, String> = registry?.sources().orEmpty().associate { it.name to it.displayName }

    /** The providers each loaded plugin registered, by plugin id. */
    fun sources(): Map<String, List<SourceRef>> = registry?.installed().orEmpty()
        .associate { plugin -> plugin.id to plugin.sources.map(CloudstreamSourceRuntime::sourceRef) }

    /** True when [plugins] (the Cloudstream ones of a plugin set) differ from what is loaded. */
    @Synchronized
    fun differs(plugins: List<SourceHostPlugin>): Boolean {
        val loaded = registry?.installed().orEmpty().associate { it.id to it.sha256 }
        return loaded != plugins.associate { it.id to sha256Of(it) }
    }

    /**
     * Loads what [plugins] adds or changes and unloads what it drops; [publish] runs after the new plugins loaded and
     * before the dropped ones go, so a failed load leaves the install record as it was. A plugin that fails to load
     * fails the whole call unless [tolerant] (start-up keeps the other plugins working).
     */
    @Synchronized
    fun update(plugins: List<SourceHostPlugin>, tolerant: Boolean = false, publish: () -> Unit = {}) {
        val wanted = plugins.associateBy { it.id }
        val current = registry?.installed().orEmpty().associateBy { it.id }
        val changed = plugins.filter { current[it.id]?.sha256 != sha256Of(it) }
        val loaded = mutableListOf<String>()
        try {
            for (plugin in changed) {
                val start = System.nanoTime()
                try {
                    registry().load(Path.of(plugin.path), plugin.id, sha256Of(plugin))
                    loaded += plugin.id
                } catch (failure: Exception) {
                    if (!tolerant) throw failure
                    System.err.println("[source-host] Cloudstream plugin ${plugin.id} failed to load")
                    failure.printStackTrace()
                }
                System.err.println("[source-host] cloudstream ${plugin.id}: ${(System.nanoTime() - start) / 1_000_000} ms")
            }
            publish()
        } catch (failure: Throwable) {
            loaded.forEach { id -> runCatching { registry?.unload(id) } }
            throw failure
        }
        (current.keys - wanted.keys).forEach { registry?.unload(it) }
        pruneCache(plugins)
    }

    private fun registry(): CloudstreamPluginRegistry = registry ?: CloudstreamPluginRegistry(cache, context, client)
        .also { created ->
            registry = created
            runtime = CloudstreamSourceRuntime(created, images)
        }

    /** Converted classes of plugins no longer installed (their names start with the plugin's SHA-256). */
    private fun pruneCache(plugins: List<SourceHostPlugin>) {
        if (!Files.isDirectory(cache)) return
        val kept = plugins.map(::sha256Of).toSet()
        Files.list(cache).use { files -> files.toList() }.forEach { file ->
            val hash = file.fileName.toString().substringBefore('-').substringBefore('.')
            if (hash.length == 64 && hash !in kept) runCatching { Files.deleteIfExists(file) }
        }
    }

    @Synchronized
    override fun close() {
        registry?.close()
        registry = null
        runtime = null
    }

    private fun live(sourceName: String): CloudstreamSourceRuntime =
        runtime?.takeIf { owns(sourceName) } ?: throw SourceUnavailableException(sourceName)

    /** The route's runtime: forwards to the registry's runtime once there is one. */
    private inner class Delegate : SourceRuntime {
        override suspend fun getSources(): List<SourceRef> = runtime?.getSources().orEmpty()
        override suspend fun describe(sourceName: String) = live(sourceName).describe(sourceName)
        override suspend fun getFilterOptions(sourceName: String) = live(sourceName).getFilterOptions(sourceName)
        override suspend fun getList(sourceName: String, offset: Int, order: String?, filter: SourceFilter?) =
            live(sourceName).getList(sourceName, offset, order, filter)
        override suspend fun getDetails(content: SourceContent, fetchMode: SourceDetailsFetchMode) =
            live(content.source.name).getDetails(content, fetchMode)
        override suspend fun getPages(chapter: SourceChapter, nextChapterUrl: String?) =
            live(chapter.source.name).getPages(chapter, nextChapterUrl)
        override suspend fun getPageUrl(page: SourcePage) = live(page.source.name).getPageUrl(page)
        override suspend fun getRelated(content: SourceContent) = live(content.source.name).getRelated(content)
        override suspend fun fetchCover(content: SourceContent, large: Boolean) =
            live(content.source.name).fetchCover(content, large)

        /** The provider's site, for the app's browser verification. */
        override suspend fun browserSession(sourceName: String): SourceBrowserSession {
            live(sourceName)
            val url = registry?.source(sourceName)?.api?.mainUrl?.takeIf(String::isNotBlank)
                ?: throw SourceOperationUnsupportedException()
            return challengeSession(url) ?: SourceBrowserSession(url, USER_AGENT)
        }

        /** Plugins share the platform client's cookie jar, so a clearance or login reaches every request of the site. */
        override suspend fun importCookies(sourceName: String, url: String, cookies: List<String>): Int {
            live(sourceName)
            val httpUrl = url.toHttpUrlOrNull() ?: throw SourceInvalidArgumentException()
            val parsed = cookies.mapNotNull { Cookie.parse(httpUrl, it) }
            client.cookieJar.saveFromResponse(httpUrl, parsed)
            return parsed.size
        }
    }

    companion object {
        private fun sha256Of(plugin: SourceHostPlugin): String = plugin.sha256 ?: Files.newInputStream(Path.of(plugin.path))
            .use { input ->
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(8192)
                while (true) { val size = input.read(buffer); if (size < 0) break; digest.update(buffer, 0, size) }
                digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            }
    }
}
