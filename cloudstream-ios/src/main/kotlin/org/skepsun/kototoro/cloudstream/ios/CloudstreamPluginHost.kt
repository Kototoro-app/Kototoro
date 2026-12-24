package org.skepsun.kototoro.cloudstream.ios

import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import kotlinx.coroutines.withContext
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
import org.skepsun.kototoro.core.source.SourcePreferenceValue
import org.skepsun.kototoro.core.source.SourceRef
import org.skepsun.kototoro.core.source.SourceRuntime
import org.skepsun.kototoro.core.source.SourceUnavailableException
import org.skepsun.kototoro.source.host.CloudstreamArtifacts
import org.skepsun.kototoro.source.host.SourceHostPlugin
import org.skepsun.kototoro.source.host.SourceHostPluginKey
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

    /** Challenges plugin requests met, for calls whose plugin swallowed them. */
    val challenges = CloudstreamChallenges()

    /** Owns the loaded plugins' sources only; lists nothing until a plugin loaded. */
    val route = RoutedSourceRuntime.Route(::owns, Delegate())

    fun owns(sourceName: String): Boolean = registry?.owns(sourceName) == true

    /** Wire name → provider name, for host management replies. */
    fun titles(): Map<String, String> = registry?.sources().orEmpty().associate { it.name to it.displayName }

    /** The providers each loaded plugin registered, by Cloudstream plugin key. */
    fun sources(): Map<SourceHostPluginKey, List<SourceRef>> = registry?.installed().orEmpty().associate { plugin ->
        SourceHostPluginKey(CloudstreamArtifacts.ECOSYSTEM, plugin.id) to plugin.sources.map(CloudstreamSourceRuntime::sourceRef)
    }

    /** True when [plugins] (the Cloudstream ones of a plugin set) differ from what is loaded. */
    @Synchronized
    fun differs(plugins: List<SourceHostPlugin>): Boolean {
        val loaded = registry?.installed().orEmpty().associate { it.id to it.sha256 }
        return loaded != plugins.associate { it.id to sha256Of(it) }
    }

    /**
     * Loads what [plugins] adds or changes and unloads what it drops. New versions load next to the running ones, which
     * keep serving; [publish] runs after every new version loaded, and only then do they replace the old ones in one
     * step. A failed load or [publish] discards the new versions, so the running plugins and the install record stay as
     * they were; once [publish] succeeded, failing to unload old versions or prune their converted classes is only
     * logged, and the call still succeeds with the new versions running. A plugin that fails to load fails the whole call unless [tolerant] (start-up keeps the other plugins
     * working, and a failed update keeps that plugin's running version).
     */
    @Synchronized
    fun update(plugins: List<SourceHostPlugin>, tolerant: Boolean = false, publish: () -> Unit = {}) {
        val wanted = plugins.associateBy { it.id }
        val current = registry?.installed().orEmpty().associateBy { it.id }
        val changed = plugins.filter { current[it.id]?.sha256 != sha256Of(it) }
        val staged = mutableListOf<CloudstreamPluginRegistry.Staged>()
        try {
            for (plugin in changed) {
                val start = System.nanoTime()
                try {
                    staged += registry().stage(Path.of(plugin.path), plugin.id, sha256Of(plugin))
                } catch (failure: Exception) {
                    if (!tolerant) throw failure
                    System.err.println("[source-host] Cloudstream plugin ${plugin.id} failed to load")
                    failure.printStackTrace()
                }
                System.err.println("[source-host] cloudstream ${plugin.id}: ${(System.nanoTime() - start) / 1_000_000} ms")
            }
            publish()
        } catch (failure: Throwable) {
            staged.forEach { runCatching { it.discard() } }
            throw failure
        }
        // The record is written: the new versions take over in one step, so what runs matches it. Commits only swap
        // the registry's entries; the old versions' release behind them never throws.
        staged.forEach { it.commit() }
        // Cleanup from here on cannot undo the switch: a failure only leaves something to collect later.
        for (id in current.keys - wanted.keys) {
            runCatching { registry?.unload(id) }.onFailure { warn("unloading $id failed after the update", it) }
        }
        // A version still running (its update failed under [tolerant]) keeps its converted classes.
        runCatching { pruneCache(plugins.map(::sha256Of).toSet() + registry?.installed().orEmpty().map { it.sha256 }) }
            .onFailure { warn("pruning converted plugins failed after the update", it) }
    }

    private fun warn(message: String, failure: Throwable) {
        System.err.println("[source-host] Cloudstream: $message: $failure")
    }

    private fun registry(): CloudstreamPluginRegistry = registry
        ?: CloudstreamPluginRegistry(cache, context, client, IosCloudstreamPlatform(challenges)).also { created ->
            // Behind Cloudstream's header scope, in front of the platform's Cloudflare interceptor.
            // The event listener notes each call's source on the creating thread (NiceHttp enqueues its calls).
            val base = app.baseClient
            app.baseClient = base.newBuilder().apply { interceptors().add(1, challenges.interceptor) }
                .eventListenerFactory(challenges.eventListenerFactory(base.eventListenerFactory))
                .build()
            registry = created
            runtime = CloudstreamSourceRuntime(created, images, ::avPlayerPlays)
        }

    /** Converted classes of plugins no longer installed (their names start with the plugin's SHA-256). */
    private fun pruneCache(kept: Set<String>) {
        if (!Files.isDirectory(cache)) return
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

    /**
     * Runs [block] for [sourceName]; when it fails, or ends [empty], after a request of the call met a challenge, the
     * call fails with that challenge instead (the app verifies the site and retries).
     */
    private suspend fun <T> surfacing(sourceName: String, empty: (T) -> Boolean, block: suspend () -> T): T =
        withContext(challenges.sourceContext(sourceName)) {
            val mark = challenges.mark()
            val result = try {
                block()
            } catch (error: Throwable) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                val challenge = CloudstreamChallenges.find(error) ?: challenges.since(mark, sourceName) ?: throw error
                challenges.attribute(sourceName, challenge)
                throw challenge
            }
            if (empty(result)) challenges.since(mark, sourceName)?.let { challenge ->
                challenges.attribute(sourceName, challenge)
                throw challenge
            }
            result
        }

    /** The route's runtime: forwards to the registry's runtime once there is one. */
    private inner class Delegate : SourceRuntime {
        override suspend fun getSources(): List<SourceRef> = runtime?.getSources().orEmpty()
        override suspend fun describe(sourceName: String) = live(sourceName).describe(sourceName)
        override suspend fun getFilterOptions(sourceName: String) = live(sourceName).getFilterOptions(sourceName)
        override suspend fun getPreferences(sourceName: String) = live(sourceName).getPreferences(sourceName)
        override suspend fun updatePreference(
            sourceName: String, revision: String, nodeId: String, value: SourcePreferenceValue,
        ) = live(sourceName).updatePreference(sourceName, revision, nodeId, value)
        override suspend fun getList(sourceName: String, offset: Int, order: String?, filter: SourceFilter?) =
            surfacing(sourceName, { it.isEmpty() }) { live(sourceName).getList(sourceName, offset, order, filter) }
        override suspend fun getDetails(content: SourceContent, fetchMode: SourceDetailsFetchMode) =
            surfacing(content.source.name, { false }) { live(content.source.name).getDetails(content, fetchMode) }
        override suspend fun getPages(chapter: SourceChapter, nextChapterUrl: String?) =
            surfacing(chapter.source.name, { it.isEmpty() }) { live(chapter.source.name).getPages(chapter, nextChapterUrl) }
        override suspend fun getPageUrl(page: SourcePage) = live(page.source.name).getPageUrl(page)
        override suspend fun getRelated(content: SourceContent) = live(content.source.name).getRelated(content)
        override suspend fun fetchCover(content: SourceContent, large: Boolean) =
            live(content.source.name).fetchCover(content, large)

        /**
         * The site to verify in the app's browser: the one the provider's last call failed a challenge on (an
         * extractor's host, say), else the provider's own site, with the User-Agent its requests carry — Cloudflare
         * ties a clearance to it.
         */
        override suspend fun browserSession(sourceName: String): SourceBrowserSession {
            live(sourceName)
            val plugins = registry ?: throw SourceUnavailableException(sourceName)
            val url = challenges.originOf(sourceName)
                ?: plugins.source(sourceName).api.mainUrl.takeIf(String::isNotBlank)
                ?: throw SourceOperationUnsupportedException()
            val session = challengeSession(url)
            val observed = session?.userAgent?.takeIf(String::isNotBlank) ?: challenges.userAgentOf(url)
            val userAgent = plugins.userAgents.forBrowser(sourceName, observed)
            return session?.copy(userAgent = userAgent) ?: SourceBrowserSession(url, userAgent)
        }

        /**
         * Plugins share the platform client's cookie jar (persisted with the other extensions' cookies), so a
         * clearance or login reaches every request of the site, including [CloudflareKiller]'s cookie headers.
         */
        override suspend fun importCookies(sourceName: String, url: String, cookies: List<String>): Int {
            live(sourceName)
            val kept = CloudstreamChallenges.importCookies(client.cookieJar, url, cookies)
            if (kept < 0) throw SourceInvalidArgumentException()
            if (kept > 0) challenges.cleared(sourceName)
            return kept
        }
    }

    companion object {
        /** AVPlayer plays progressive files and HLS; DASH manifests and torrents it cannot open. */
        fun avPlayerPlays(type: ExtractorLinkType): Boolean = type == ExtractorLinkType.VIDEO || type == ExtractorLinkType.M3U8

        private fun sha256Of(plugin: SourceHostPlugin): String = plugin.sha256 ?: Files.newInputStream(Path.of(plugin.path))
            .use { input ->
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(8192)
                while (true) { val size = input.read(buffer); if (size < 0) break; digest.update(buffer, 0, size) }
                digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            }
    }
}
