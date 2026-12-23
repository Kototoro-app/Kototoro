package org.skepsun.kototoro.source.host

import java.io.Closeable
import org.skepsun.kototoro.core.source.RoutedSourceRuntime
import org.skepsun.kototoro.core.source.SourcePreferenceStore

/** Desktop embedding owns compatibility initialization; the session closes it after all extension loaders. */
interface SourceHostPlatform : Closeable {
    fun initialize(): ClassLoader
}

/** Optional SPI. Bind Application.getSharedPreferences before returning, before any extension constructor runs. */
interface SourceHostPreferencePlatform : SourceHostPlatform {
    fun initialize(preferences: SourcePreferenceStore): ClassLoader
}

/** Optional settings capability: returns a Context from the already initialized parent AndroidCompat runtime. */
interface SourceHostPreferenceUiPlatform : SourceHostPreferencePlatform {
    fun preferenceContext(): Any
}

/**
 * Optional SPI for ecosystems beyond the Tachiyomi ABI (parser plugin JARs). Called once after the Mihon registry is
 * loaded; the returned routes are consulted after Mihon/Tsundoku and Aniyomi, and [SourceHostRuntimes.close] runs
 * before the registry and platform close. [plugins] carry absolute paths.
 */
interface SourceHostRuntimePlatform : SourceHostPlatform {
    fun openRuntimes(
        plugins: List<SourceHostPlugin>,
        images: SourceImageStore?,
        preferences: SourcePreferenceStore?,
    ): SourceHostRuntimes
}

/**
 * What tells installed plugins apart: their ecosystem and ID. Package names are only unique within an ecosystem, so
 * a parser JAR, an IReader extension and a Cloudstream plugin may share one ID; anything keyed per plugin (records,
 * installs, the sources each one provides) uses this pair.
 */
data class SourceHostPluginKey(val ecosystem: String, val id: String) {
    companion object {
        /** Cloudstream plugins by their `.cs3` artifact, as stored before [SourceHostPlugin.ecosystem] existed. */
        fun of(plugin: SourceHostPlugin): SourceHostPluginKey = SourceHostPluginKey(
            if (CloudstreamArtifacts.isCloudstream(plugin)) CloudstreamArtifacts.ECOSYSTEM else plugin.ecosystem,
            plugin.id,
        )
    }
}

class SourceHostRuntimes(
    val routes: List<RoutedSourceRuntime.Route>,
    /** Readable source titles keyed by wire name, for host management replies. */
    val titles: () -> Map<String, String> = { emptyMap() },
    /**
     * Sources each loaded plugin provides, by [SourceHostPluginKey] (including ones another plugin's copy shadows):
     * plugins of different ecosystems with the same ID keep their own lists.
     */
    val sources: () -> Map<SourceHostPluginKey, List<org.skepsun.kototoro.core.source.SourceRef>> = { emptyMap() },
    /**
     * Applies a new plugin set to these live runtimes, calling the publish callback before the change becomes
     * visible; false asks the host to open a full replacement instead. Loading only the changed plugin keeps
     * install time and memory flat when large parser plugins are already loaded.
     */
    val update: ((List<SourceHostPlugin>, () -> Unit) -> Boolean)? = null,
    /** Active resolution only, not all providers. Optional for compatibility with other host platforms. */
    val activeSourceOwners: () -> Map<String, String> = { emptyMap() },
    private val owner: Closeable,
) : Closeable {
    override fun close() = owner.close()
}

/**
 * Serves one plugin list with several runtimes, each owning the plugins its predicate accepts (parser plugins and
 * IReader extensions, for example). Routes and metadata are merged in [parts] order. An update that changes the
 * plugins of a single part goes to that part's [SourceHostRuntimes.update]; one that changes several asks the host
 * for a full reopen. Closing closes every part, last first.
 */
fun combineSourceHostRuntimes(
    plugins: List<SourceHostPlugin>,
    parts: List<Pair<(SourceHostPlugin) -> Boolean, SourceHostRuntimes>>,
): SourceHostRuntimes {
    val applied = parts.map { (accepts, _) -> plugins.filter(accepts) }.toMutableList()
    val lock = Any()
    return SourceHostRuntimes(
        routes = parts.flatMap { it.second.routes },
        titles = { parts.fold(emptyMap()) { all, part -> all + part.second.titles() } },
        sources = { parts.fold(emptyMap()) { all, part -> all + part.second.sources() } },
        update = update@{ next, publish ->
            synchronized(lock) {
                val wanted = parts.map { (accepts, _) -> next.filter(accepts) }
                val changed = wanted.indices.filter { wanted[it] != applied[it] }
                when (changed.size) {
                    0 -> { publish(); true }
                    1 -> {
                        val index = changed.single()
                        val update = parts[index].second.update ?: return@update false
                        update(wanted[index], publish).also { if (it) applied[index] = wanted[index] }
                    }
                    else -> false
                }
            }
        },
        activeSourceOwners = { parts.fold(emptyMap()) { all, part -> all + part.second.activeSourceOwners() } },
        owner = java.io.Closeable {
            var failure: Throwable? = null
            for ((_, part) in parts.asReversed()) {
                try { part.close() } catch (error: Throwable) {
                    if (failure == null) failure = error else failure.addSuppressed(error)
                }
            }
            failure?.let { throw it }
        },
    )
}
